package com.connect.api.support;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for black-box tests over real HTTP. All subclasses share one application context and one
 * set of containers; tests isolate themselves with unique emails/subjects instead of truncating tables.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.security.frontend-url=" + IntegrationTest.FRONTEND,
        "app.realtime.session-check-interval=500ms",
        "app.realtime.subscription-audit-interval=500ms",
        "app.calls.ring-timeout=3s",
        // Most suites send bursts from one IP and user; RateLimitTests enables limits in its own context.
        "app.rate-limit.enabled=false",
        "spring.security.oauth2.client.registration.google.client-id=connect-test",
        "spring.security.oauth2.client.registration.google.client-secret=test-secret",
        "spring.security.oauth2.client.registration.google.scope=openid,email,profile"
})
@Import(TestcontainersConfiguration.class)
public abstract class IntegrationTest {

    public static final String FRONTEND = "http://frontend.test";

    /** Stand-in for Google: a real OIDC provider issuing signed ID tokens via an interactive login form. */
    static final GenericContainer<?> OIDC_PROVIDER =
            new GenericContainer<>(DockerImageName.parse("ghcr.io/navikt/mock-oauth2-server:8.1.0"))
                    .withExposedPorts(8080)
                    .withEnv("JSON_CONFIG", "{\"interactiveLogin\": true}")
                    .waitingFor(Wait.forHttp("/google/.well-known/openid-configuration"));

    static {
        OIDC_PROVIDER.start();
    }

    @DynamicPropertySource
    static void oidcProvider(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.client.provider.google.issuer-uri", IntegrationTest::issuerUri);
    }

    static String issuerUri() {
        return "http://localhost:" + OIDC_PROVIDER.getMappedPort(8080) + "/google";
    }

    @LocalServerPort
    protected int port;

    protected TestBrowser browser() {
        return new TestBrowser("http://localhost:" + port);
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    /** A freshly registered, signed-in user with their own cookie jar. */
    public record Session(TestBrowser browser, String userId, String displayName) {
    }

    protected Session signUp(String displayName) {
        TestBrowser browser = browser().primeCsrf();
        String id = browser.post("/api/v1/auth/register", Map.of(
                        "email", uniqueEmail(displayName.toLowerCase(Locale.ROOT)),
                        "displayName", displayName,
                        "password", "correct horse"))
                .assertStatus(201).json().get("id").asString();
        return new Session(browser, id, displayName);
    }
}
