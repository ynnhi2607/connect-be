package com.connect.api.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A browser-like WebSocket client: sends the session cookie and an Origin header, collects JSON frames. */
public final class TestSocket implements WebSocket.Listener, AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
    private final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    private TestSocket() {
    }

    /** Opens /ws/v1 as {@code browser} would from {@code origin}. Fails with the handshake status code. */
    public static TestSocket connect(TestBrowser browser, String origin) {
        TestSocket listener = new TestSocket();
        String wsUrl = browser.baseUrl().replaceFirst("^http", "ws") + "/ws/v1";
        WebSocket.Builder builder = HttpClient.newHttpClient().newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .header("Origin", origin);
        String cookies = browser.cookieHeader();
        if (!cookies.isEmpty()) {
            builder.header("Cookie", cookies);
        }
        listener.socket = builder.buildAsync(URI.create(wsUrl), listener).join();
        return listener;
    }

    public static TestSocket connect(TestBrowser browser) {
        return connect(browser, IntegrationTest.FRONTEND);
    }

    public void send(Map<String, Object> frame) {
        socket.sendText(JSON.writeValueAsString(frame), true).join();
    }

    public void subscribe(String channelId) {
        send(Map.of("type", "subscribe", "channelId", channelId));
    }

    /** Next frame matching {@code filter}, skipping others; fails after the timeout. */
    public JsonNode next(Predicate<JsonNode> filter, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (true) {
                long remaining = deadline - System.nanoTime();
                JsonNode frame = remaining > 0 ? frames.poll(remaining, TimeUnit.NANOSECONDS) : null;
                if (frame == null) {
                    throw new AssertionError("No matching frame within " + timeout);
                }
                if (filter.test(frame)) {
                    return frame;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public JsonNode next(String type) {
        return next(frame -> type.equals(frame.path("type").asString()), Duration.ofSeconds(10));
    }

    /** Every frame that arrives within {@code window}. */
    public List<JsonNode> drain(Duration window) {
        List<JsonNode> received = new ArrayList<>();
        long deadline = System.nanoTime() + window.toNanos();
        try {
            long remaining;
            while ((remaining = deadline - System.nanoTime()) > 0) {
                JsonNode frame = frames.poll(remaining, TimeUnit.NANOSECONDS);
                if (frame != null) {
                    received.add(frame);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return received;
    }

    public int awaitClose(Duration timeout) {
        return closed.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            frames.add(JSON.readTree(partial.toString()));
            partial.setLength(0);
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        closed.complete(statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        closed.complete(-1);
    }

    @Override
    public void close() {
        if (!socket.isOutputClosed()) {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").exceptionally(error -> null);
        }
    }
}
