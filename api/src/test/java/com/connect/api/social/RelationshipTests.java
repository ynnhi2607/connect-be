package com.connect.api.social;

import static com.connect.api.social.SocialTestSupport.befriend;
import static com.connect.api.social.SocialTestSupport.relationshipType;
import static com.connect.api.social.SocialTestSupport.setRelationship;
import static com.connect.api.social.SocialTestSupport.username;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

class RelationshipTests extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void newAccountsGetAUsernameDerivedFromTheirNameAndCanChangeIt() {
        var browser = browser().primeCsrf();
        String id = browser.post("/api/v1/auth/register", Map.of("email", uniqueEmail("anale"),
                "displayName", "Ána Lê", "password", "correct horse")).assertStatus(201).json().get("id").asString();
        Session ana = new Session(browser, id, "Ána Lê");
        assertThat(username(ana)).as("accents stripped, random suffix").matches("anale\\d{4}");

        String wanted = "ana." + UUID.randomUUID().toString().substring(0, 8);
        JsonNode profile = ana.browser().exchange("PUT", "/api/v1/me/username",
                Map.of("username", "@" + wanted.toUpperCase()), Map.of()).assertStatus(200).json();
        assertThat(profile.get("username").asString()).isEqualTo(wanted);

        Session bob = signUp("Bob");
        JsonNode taken = bob.browser().exchange("PUT", "/api/v1/me/username", Map.of("username", wanted), Map.of())
                .assertStatus(409).json();
        assertThat(taken.get("code").asString()).isEqualTo("username_taken");
        assertThat(bob.browser().exchange("PUT", "/api/v1/me/username", Map.of("username", "no spaces"), Map.of())
                .assertStatus(422).json().get("code").asString()).isEqualTo("invalid_username");
    }

    @Test
    void aRequestByUsernameIsAcceptedByTheOtherSide() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");

        JsonNode sent = ana.browser().post("/api/v1/relationships", Map.of("username", "@" + username(bob)))
                .assertStatus(200).json();
        assertThat(sent.get("type").asString()).isEqualTo("OUTGOING");
        assertThat(sent.get("user").get("displayName").asString()).isEqualTo("Bob");
        assertThat(relationshipType(bob, ana)).isEqualTo("INCOMING");

        assertThat(setRelationship(bob, ana, "FRIEND").assertStatus(200).json().get("type").asString())
                .isEqualTo("FRIEND");
        assertThat(relationshipType(ana, bob)).isEqualTo("FRIEND");
        assertThat(relationshipType(bob, ana)).isEqualTo("FRIEND");

        bob.browser().delete("/api/v1/relationships/" + ana.userId()).assertStatus(204);
        assertThat(relationshipType(ana, bob)).isEqualTo("NONE");
    }

    @Test
    void aNewDisplayNameIsTrimmedAndSeenByFriends() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);

        JsonNode profile = ana.browser().exchange("PUT", "/api/v1/me/display-name",
                Map.of("displayName", "  Ana Lê  "), Map.of()).assertStatus(200).json();
        assertThat(profile.get("displayName").asString()).isEqualTo("Ana Lê");

        JsonNode friends = bob.browser().get("/api/v1/relationships").assertStatus(200).json();
        assertThat(friends.toString()).contains("\"displayName\":\"Ana Lê\"");

        assertThat(ana.browser().exchange("PUT", "/api/v1/me/display-name", Map.of("displayName", "   "), Map.of())
                .assertStatus(400).json().get("code").asString()).isEqualTo("validation_failed");
        assertThat(ana.browser().exchange("PUT", "/api/v1/me/display-name",
                Map.of("displayName", "x".repeat(81)), Map.of()).assertStatus(400).json().get("code").asString())
                .isEqualTo("validation_failed");
    }

    @Test
    void unknownUsernamesAndSelfRequestsAreRejected() {
        Session ana = signUp("Ana");
        assertThat(ana.browser().post("/api/v1/relationships", Map.of("username", "nobody_" + System.nanoTime()))
                .assertStatus(404).json().get("code").asString()).isEqualTo("user_not_found");
        assertThat(setRelationship(ana, ana, "FRIEND").assertStatus(422).json().get("code").asString())
                .isEqualTo("cannot_target_self");
    }

    @Test
    void decliningAndCancellingRemoveThePendingRequest() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        setRelationship(ana, bob, "FRIEND").assertStatus(200);

        bob.browser().delete("/api/v1/relationships/" + ana.userId()).assertStatus(204);
        assertThat(relationshipType(ana, bob)).isEqualTo("NONE");

        setRelationship(ana, bob, "FRIEND").assertStatus(200);
        ana.browser().delete("/api/v1/relationships/" + bob.userId()).assertStatus(204);
        assertThat(relationshipType(bob, ana)).isEqualTo("NONE");
    }

    @Test
    void blockingEndsTheFriendshipAndStaysPrivate() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);

        assertThat(setRelationship(ana, bob, "BLOCKED").assertStatus(200).json().get("type").asString())
                .isEqualTo("BLOCKED");

        assertThat(relationshipType(ana, bob)).isEqualTo("BLOCKED");
        assertThat(relationshipType(bob, ana)).as("a block is never shown to the blocked user").isEqualTo("NONE");
        assertThat(setRelationship(bob, ana, "FRIEND").assertStatus(403).json().get("code").asString())
                .as("same answer as any refused request").isEqualTo("friend_request_not_allowed");
        assertThat(setRelationship(ana, bob, "FRIEND").assertStatus(409).json().get("code").asString())
                .isEqualTo("user_blocked");

        ana.browser().delete("/api/v1/relationships/" + bob.userId()).assertStatus(204);
        setRelationship(bob, ana, "FRIEND").assertStatus(200);
        assertThat(relationshipType(ana, bob)).isEqualTo("INCOMING");
    }

    /**
     * Crossing requests: both people press "add friend" at the same moment, many pairs at once. Every
     * pair must end as exactly one friendship with no request left over, never as two pending requests.
     */
    @Test
    void simultaneousCrossingRequestsBecomeExactlyOneFriendship() throws Exception {
        int pairs = 10;
        List<Session[]> sessions = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            sessions.add(new Session[] {signUp("Left" + i), signUp("Right" + i)});
        }
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Session[] pair : sessions) {
                for (int side = 0; side < 2; side++) {
                    Session actor = pair[side];
                    Session target = pair[1 - side];
                    results.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return setRelationship(actor, target, "FRIEND").status();
                    }));
                }
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        }

        for (Session[] pair : sessions) {
            UUID a = UUID.fromString(pair[0].userId());
            UUID b = UUID.fromString(pair[1].userId());
            assertThat(count("select count(*) from friendships where user_low in (?, ?) and user_high in (?, ?)",
                    a, b, a, b)).isEqualTo(1);
            assertThat(count("select count(*) from friend_requests where sender_id in (?, ?) and recipient_id in (?, ?)",
                    a, b, a, b)).isZero();
        }
    }

    private long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }
}
