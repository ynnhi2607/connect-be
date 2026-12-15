package com.connect.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** End-to-end authorization-code flow against a real OIDC provider (signed ID tokens, nonce, state). */
class GoogleSignInTests extends IntegrationTest {

    private static Map<String, Object> claims(String email, boolean verified) {
        return Map.of("email", email, "email_verified", verified, "name", "Oidc Person");
    }

    @Test
    void providersEndpointAdvertisesGoogle() {
        var providers = browser().get("/api/v1/auth/providers").assertStatus(200).json();

        assertThat(providers.get(0).get("id").asString()).isEqualTo("google");
        assertThat(providers.get(0).get("authorizationUrl").asString()).isEqualTo("/oauth2/authorization/google");
    }

    @Test
    void firstSignInCreatesAnAccountWithoutPassword() {
        var browser = browser();
        String email = uniqueEmail("new-google");

        var landing = browser.signInWithGoogle("sub-" + UUID.randomUUID(), claims(email, true));

        assertThat(landing.toString()).isEqualTo(FRONTEND + "/app");
        var me = browser.get("/api/v1/me").assertStatus(200).json();
        assertThat(me.get("email").asString()).isEqualTo(email);
        assertThat(me.get("displayName").asString()).isEqualTo("Oidc Person");
        assertThat(me.get("hasPassword").asBoolean()).isFalse();
        assertThat(me.get("identities").get(0).get("provider").asString()).isEqualTo("google");
    }

    @Test
    void returningUserIsMatchedBySubjectEvenIfTheirEmailChanged() {
        String subject = "sub-" + UUID.randomUUID();
        var first = browser();
        first.signInWithGoogle(subject, claims(uniqueEmail("before"), true));
        String id = first.get("/api/v1/me").json().get("id").asString();

        var second = browser();
        second.signInWithGoogle(subject, claims(uniqueEmail("after"), true));

        assertThat(second.get("/api/v1/me").json().get("id").asString()).isEqualTo(id);
    }

    @Test
    void unverifiedEmailIsRejected() {
        var browser = browser();

        var landing = browser.signInWithGoogle("sub-" + UUID.randomUUID(), claims(uniqueEmail("unverified"), false));

        assertThat(landing.toString()).isEqualTo(FRONTEND + "/auth?error=email_not_verified");
        browser.get("/api/v1/me").assertStatus(401);
    }

    @Test
    void existingPasswordAccountIsNeverMergedAutomatically() {
        String email = uniqueEmail("victim");
        browser().primeCsrf().post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Victim", "password", "correct horse")).assertStatus(201);

        var attacker = browser();
        var landing = attacker.signInWithGoogle("sub-" + UUID.randomUUID(), claims(email, true));

        assertThat(landing.toString()).isEqualTo(FRONTEND + "/auth?error=account_exists_link_required");
        attacker.get("/api/v1/me").assertStatus(401);
    }

    @Test
    void signedInUserCanExplicitlyLinkGoogleAndThenSignInWithIt() {
        String email = uniqueEmail("linker");
        String subject = "sub-" + UUID.randomUUID();
        var browser = browser().primeCsrf();
        String id = browser.post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Linker", "password", "correct horse"))
                .assertStatus(201).json().get("id").asString();

        var link = browser.post("/api/v1/me/identities/google/link", null).assertStatus(200).json();
        assertThat(link.get("authorizationUrl").asString()).isEqualTo("/oauth2/authorization/google");
        var landing = browser.signInWithGoogle(subject, claims(email, true));

        assertThat(landing.toString()).isEqualTo(FRONTEND + "/settings");
        var me = browser.get("/api/v1/me").assertStatus(200).json();
        assertThat(me.get("id").asString()).isEqualTo(id);
        assertThat(me.get("identities").get(0).get("provider").asString()).isEqualTo("google");

        var fresh = browser();
        fresh.signInWithGoogle(subject, claims(email, true));
        assertThat(fresh.get("/api/v1/me").json().get("id").asString()).isEqualTo(id);
    }

    @Test
    void anIdentityLinkedToSomeoneElseCannotBeLinkedAgain() {
        String subject = "sub-" + UUID.randomUUID();
        browser().signInWithGoogle(subject, claims(uniqueEmail("owner"), true));

        var other = browser().primeCsrf();
        other.post("/api/v1/auth/register",
                Map.of("email", uniqueEmail("other"), "displayName", "Other", "password", "correct horse"))
                .assertStatus(201);
        other.post("/api/v1/me/identities/google/link", null).assertStatus(200);
        var landing = other.signInWithGoogle(subject, claims(uniqueEmail("owner"), true));

        assertThat(landing.toString()).isEqualTo(FRONTEND + "/settings?error=identity_linked_to_other_user");
    }

    @Test
    void theOnlySignInMethodCannotBeUnlinked() {
        var browser = browser();
        browser.signInWithGoogle("sub-" + UUID.randomUUID(), claims(uniqueEmail("only-google"), true));
        browser.primeCsrf();

        var problem = browser.delete("/api/v1/me/identities/google").assertStatus(409);

        assertThat(problem.json().get("code").asString()).isEqualTo("last_sign_in_method");
    }

    @Test
    void googleCanBeUnlinkedWhenAPasswordExists() {
        String email = uniqueEmail("unlinker");
        var browser = browser().primeCsrf();
        browser.post("/api/v1/auth/register",
                Map.of("email", email, "displayName", "Unlinker", "password", "correct horse")).assertStatus(201);
        browser.post("/api/v1/me/identities/google/link", null).assertStatus(200);
        browser.signInWithGoogle("sub-" + UUID.randomUUID(), claims(email, true));
        browser.primeCsrf();

        browser.delete("/api/v1/me/identities/google").assertStatus(204);

        assertThat(browser.get("/api/v1/me").json().get("identities").isEmpty()).isTrue();
    }
}
