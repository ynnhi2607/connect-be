package com.connect.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PasswordAuthTests extends IntegrationTest {

    @Test
    void registerStartsASessionAndReturnsTheProfile() {
        var browser = browser().primeCsrf();
        String email = uniqueEmail("Alice");

        var registered = browser.post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "  Alice  ", "password", "correct horse")).assertStatus(201);

        assertThat(registered.json().get("email").asString()).isEqualTo(email.toLowerCase());
        assertThat(registered.json().get("displayName").asString()).isEqualTo("Alice");
        assertThat(registered.json().get("hasPassword").asBoolean()).isTrue();
        assertThat(browser.cookie("CONNECT_SESSION")).isPresent();

        var me = browser.get("/api/v1/me").assertStatus(200);
        assertThat(me.json().get("id").asString()).isEqualTo(registered.json().get("id").asString());
    }

    @Test
    void loginIsCaseInsensitiveOnEmailAndRotatesTheCsrfToken() {
        String email = uniqueEmail("bob");
        browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Bob", "password", "correct horse")).assertStatus(201);

        var browser = browser().primeCsrf();
        String anonymousToken = browser.cookie("XSRF-TOKEN").orElseThrow();
        browser.post("/api/v1/auth/login", Map.of("email", email.toUpperCase(), "password", "correct horse"))
                .assertStatus(200);

        assertThat(browser.cookie("XSRF-TOKEN")).isPresent().get().isNotEqualTo(anonymousToken);
        browser.get("/api/v1/me").assertStatus(200);
    }

    @Test
    void wrongPasswordAndUnknownEmailAreIndistinguishable() {
        String email = uniqueEmail("carol");
        browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Carol", "password", "correct horse")).assertStatus(201);

        var wrongPassword = browser().primeCsrf()
                .post("/api/v1/auth/login", Map.of("email", email, "password", "wrong password"))
                .assertStatus(401);
        var unknownEmail = browser().primeCsrf()
                .post("/api/v1/auth/login", Map.of("email", uniqueEmail("nobody"), "password", "wrong password"))
                .assertStatus(401);

        assertThat(wrongPassword.json().get("code").asString()).isEqualTo("invalid_credentials");
        assertThat(unknownEmail.json().get("code").asString()).isEqualTo("invalid_credentials");
        assertThat(wrongPassword.json().get("detail")).isEqualTo(unknownEmail.json().get("detail"));
    }

    @Test
    void duplicateEmailIsAConflictRegardlessOfCase() {
        String email = uniqueEmail("dave");
        browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Dave", "password", "correct horse")).assertStatus(201);

        var conflict = browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", email.toUpperCase(), "displayName", "Dave 2", "password", "correct horse"))
                .assertStatus(409);

        assertThat(conflict.json().get("code").asString()).isEqualTo("email_taken");
    }

    @Test
    void invalidInputReturnsFieldErrorsAsProblemDetails() {
        var problem = browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", "not-an-email", "displayName", "", "password", "short")).assertStatus(400);

        assertThat(problem.raw().headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(problem.json().get("code").asString()).isEqualTo("validation_failed");
        assertThat(problem.json().get("errors").valueStream().map(error -> error.get("field").asString()))
                .containsExactlyInAnyOrder("email", "displayName", "password");
        assertThat(problem.json().get("requestId").asString()).isNotBlank();
    }

    @Test
    void passwordsLongerThan72BytesAreRejectedInsteadOfTruncated() {
        // 30 three-byte characters: within the 72-character limit but 90 bytes long.
        var problem = browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", uniqueEmail("erin"), "displayName", "Erin", "password", "€".repeat(30)))
                .assertStatus(422);

        assertThat(problem.json().get("code").asString()).isEqualTo("password_too_long");
    }

    @Test
    void stateChangingRequestsWithoutCsrfTokenAreRejected() {
        var problem = browser().primeCsrf().postWithoutCsrf("/api/v1/auth/register",
                Map.of("email", uniqueEmail("frank"), "displayName", "Frank", "password", "correct horse"))
                .assertStatus(403);

        assertThat(problem.json().get("code").asString()).isEqualTo("forbidden");
    }

    @Test
    void unauthenticatedRequestsGetA401ProblemWithTheRequestId() {
        var problem = browser().get("/api/v1/me").assertStatus(401);

        assertThat(problem.json().get("code").asString()).isEqualTo("unauthenticated");
        assertThat(problem.header("X-Request-Id")).hasValue(problem.json().get("requestId").asString());
    }

    @Test
    void logoutInvalidatesTheServerSideSession() {
        var browser = browser().primeCsrf();
        browser.post("/api/v1/auth/register",
                Map.of("email", uniqueEmail("grace"), "displayName", "Grace", "password", "correct horse"))
                .assertStatus(201);
        String stolenSession = browser.cookie("CONNECT_SESSION").orElseThrow();

        browser.post("/api/v1/auth/logout", null).assertStatus(204);
        browser.get("/api/v1/me").assertStatus(401);

        var attacker = browser();
        attacker.replaceCookie("CONNECT_SESSION", stolenSession);
        attacker.get("/api/v1/me").assertStatus(401);
    }
}
