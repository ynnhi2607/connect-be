package com.connect.api.support;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A minimal browser: keeps cookies, never follows redirects automatically and, like the SPA, echoes
 * the {@code XSRF-TOKEN} cookie in the {@code X-XSRF-TOKEN} header on unsafe requests.
 */
public final class TestBrowser {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String baseUrl;
    private final CookieManager cookies;
    private final HttpClient client;

    TestBrowser(String baseUrl) {
        this(baseUrl, new CookieManager(null, CookiePolicy.ACCEPT_ALL));
    }

    private TestBrowser(String baseUrl, CookieManager cookies) {
        this.baseUrl = baseUrl;
        this.cookies = cookies;
        this.client = HttpClient.newBuilder()
                .cookieHandler(cookies)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /**
     * The same browser (same cookie jar, so the same session) talking to another backend instance.
     * Cookies for {@code localhost} are port-agnostic, like in a real browser behind a load balancer.
     */
    public TestBrowser on(String otherBaseUrl) {
        return new TestBrowser(otherBaseUrl, cookies);
    }

    public Response post(String path, Object body, Map<String, String> headers) {
        return exchange("POST", path, body, headers);
    }

    /** Any unsafe method with optional JSON body and extra headers (CSRF added automatically). */
    public Response exchange(String method, String path, Object body, Map<String, String> headers) {
        HttpRequest.Builder builder = withCsrf(request(path));
        headers.forEach(builder::header);
        if (body == null) {
            return send(builder.method(method, HttpRequest.BodyPublishers.noBody()));
        }
        builder.header("Content-Type", "application/json");
        return send(builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))));
    }

    /** PUT with a raw (non-JSON) body, e.g. an image upload. */
    public Response putBytes(String path, byte[] body, String contentType) {
        return send(withCsrf(request(path)).header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)));
    }

    public Response get(String pathOrUrl) {
        return send(request(pathOrUrl).GET());
    }

    public Response get(String pathOrUrl, String accept) {
        return send(request(pathOrUrl).setHeader("Accept", accept).GET());
    }

    public Response post(String path, Object body) {
        return send(withCsrf(request(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : JSON.writeValueAsString(body))));
    }

    public Response patch(String path, Object body) {
        return send(withCsrf(request(path))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))));
    }

    public Response postWithoutCsrf(String path, Object body) {
        return send(request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))));
    }

    public Response delete(String path) {
        return send(withCsrf(request(path)).DELETE());
    }

    /** Fetches a CSRF token the way the SPA does on start-up. */
    public TestBrowser primeCsrf() {
        get("/api/v1/auth/csrf").assertStatus(200);
        return this;
    }

    /** The Cookie header a browser would send to this origin (used for WebSocket handshakes). */
    public String cookieHeader() {
        return cookies.getCookieStore().getCookies().stream()
                .map(cookie -> cookie.getName() + "=" + cookie.getValue())
                .collect(java.util.stream.Collectors.joining("; "));
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Optional<String> cookie(String name) {
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals(name))
                .map(HttpCookie::getValue)
                .findFirst();
    }

    public void replaceCookie(String name, String value) {
        var store = cookies.getCookieStore();
        store.getCookies().stream().filter(cookie -> cookie.getName().equals(name)).toList()
                .forEach(cookie -> store.remove(null, cookie));
        HttpCookie cookie = new HttpCookie(name, value);
        cookie.setPath("/");
        cookie.setVersion(0);
        store.add(URI.create(baseUrl), cookie);
    }

    /**
     * Drives the full authorization-code flow against the mock provider: app redirect, provider login
     * form, callback with code, and finally the app's redirect back to the frontend.
     *
     * @return the frontend URL the app redirected the browser to
     */
    public URI signInWithGoogle(String subject, Map<String, Object> claims) {
        Response start = get("/oauth2/authorization/google").assertStatus(302);
        URI authorize = start.location();
        get(authorize.toString()).assertStatus(200);

        String form = "username=" + encode(subject) + "&claims=" + encode(JSON.writeValueAsString(claims));
        Response login = send(HttpRequest.newBuilder(authorize)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))).assertStatus(302);

        Response callback = get(login.location().toString()).assertStatus(302);
        return callback.location();
    }

    private HttpRequest.Builder request(String pathOrUrl) {
        String url = pathOrUrl.startsWith("http") ? pathOrUrl : baseUrl + pathOrUrl;
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json, text/html");
    }

    private HttpRequest.Builder withCsrf(HttpRequest.Builder builder) {
        cookie("XSRF-TOKEN").ifPresent(token -> builder.header("X-XSRF-TOKEN", token));
        return builder;
    }

    private Response send(HttpRequest.Builder builder) {
        try {
            return new Response(client.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public record Response(HttpResponse<String> raw) {

        public int status() {
            return raw.statusCode();
        }

        public JsonNode json() {
            return JSON.readTree(raw.body());
        }

        public URI location() {
            return raw.uri().resolve(raw.headers().firstValue("Location").orElseThrow());
        }

        public Optional<String> header(String name) {
            return raw.headers().firstValue(name);
        }

        public Response assertStatus(int expected) {
            if (raw.statusCode() != expected) {
                throw new AssertionError("Expected HTTP " + expected + " but got " + raw.statusCode()
                        + " for " + raw.request().method() + " " + raw.uri() + "\n" + raw.body());
            }
            return this;
        }
    }
}
