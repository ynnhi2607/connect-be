package com.connect.api.messaging;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MessagingApiTests extends IntegrationTest {

    @Test
    void sendingReturnsTheCommittedMessageWithItsSequence() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);

        var response = send(ana.browser(), channelId, "  hello world  ").assertStatus(201);
        JsonNode message = response.json();

        assertThat(response.header("Idempotent-Replayed")).hasValue("false");
        assertThat(message.get("seq").isString()).as("seq is a decimal string for JavaScript").isTrue();
        assertThat(message.get("seq").asString()).isEqualTo("1");
        assertThat(message.get("body").asString()).isEqualTo("hello world");
        assertThat(message.get("authorId").asString()).isEqualTo(ana.userId());
        assertThat(message.get("authorName").asString()).isEqualTo("Ana");
        assertThat(message.get("version").asInt()).isEqualTo(1);
    }

    @Test
    void retryingWithTheSameKeyReplaysTheOriginalResult() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String key = UUID.randomUUID().toString();

        JsonNode first = send(ana.browser(), channelId, key, "only once").assertStatus(201).json();
        var retry = send(ana.browser(), channelId, key, "only once").assertStatus(200);

        assertThat(retry.header("Idempotent-Replayed")).hasValue("true");
        assertThat(retry.json()).isEqualTo(first);
        JsonNode history = ana.browser().get("/api/v1/channels/" + channelId + "/messages").json();
        assertThat(history.get("messages")).hasSize(1);
        assertThat(history.get("head").asString()).isEqualTo("1");
    }

    /** T03: same key, different request: 409 and no extra event. */
    @Test
    void reusingAKeyForADifferentMessageIsAConflict() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String key = UUID.randomUUID().toString();
        send(ana.browser(), channelId, key, "original").assertStatus(201);

        JsonNode problem = send(ana.browser(), channelId, key, "something else").assertStatus(409).json();

        assertThat(problem.get("code").asString()).isEqualTo("idempotency_key_reused");
        JsonNode history = ana.browser().get("/api/v1/channels/" + channelId + "/messages").json();
        assertThat(history.get("head").asString()).isEqualTo("1");
        assertThat(history.get("messages").get(0).get("body").asString()).isEqualTo("original");
    }

    @Test
    void keysAreScopedToTheActorSoUsersCannotCollide() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session bob = signUp("Bob");
        joinServerOf(ana, bob, channelId);
        String sharedKey = UUID.randomUUID().toString();

        send(ana.browser(), channelId, sharedKey, "from ana").assertStatus(201);
        send(bob.browser(), channelId, sharedKey, "from bob").assertStatus(201);
    }

    @Test
    void historyPagesBackwardsWithAKeysetCursor() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        for (int i = 1; i <= 5; i++) {
            send(ana.browser(), channelId, "message " + i).assertStatus(201);
        }
        String messages = "/api/v1/channels/" + channelId + "/messages";

        JsonNode latest = ana.browser().get(messages + "?limit=2").assertStatus(200).json();
        assertThat(bodies(latest)).containsExactly("message 4", "message 5");
        assertThat(latest.get("hasMore").asBoolean()).isTrue();
        assertThat(latest.get("head").asString()).isEqualTo("5");

        JsonNode older = ana.browser().get(messages + "?limit=2&before=" + latest.get("nextBefore").asString()).json();
        assertThat(bodies(older)).containsExactly("message 2", "message 3");

        JsonNode oldest = ana.browser().get(messages + "?limit=2&before=" + older.get("nextBefore").asString()).json();
        assertThat(bodies(oldest)).containsExactly("message 1");
        assertThat(oldest.get("hasMore").asBoolean()).isFalse();
    }

    @Test
    void emptyAndOversizedMessagesAreRejected() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);

        assertThat(send(ana.browser(), channelId, "   \n ").assertStatus(422).json().get("code").asString())
                .isEqualTo("message_empty");
        // 4001 characters, but emoji are two UTF-16 units each: the limit counts characters, not units.
        assertThat(send(ana.browser(), channelId, "😀".repeat(4001)).assertStatus(422).json().get("code").asString())
                .isEqualTo("message_too_long");
        send(ana.browser(), channelId, "😀".repeat(4000)).assertStatus(201);
    }

    @Test
    void anIdempotencyKeyIsRequired() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);

        JsonNode problem = ana.browser().post("/api/v1/channels/" + channelId + "/messages",
                Map.of("body", "no key")).assertStatus(400).json();

        assertThat(problem.get("code").asString()).isEqualTo("bad_request");
        ana.browser().post("/api/v1/channels/" + channelId + "/messages", Map.of("body", "bad key"),
                Map.of("Idempotency-Key", "not-a-uuid")).assertStatus(400);
    }

    @Test
    void outsidersCanNeitherReadNorWrite() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session eve = signUp("Eve");

        assertThat(send(eve.browser(), channelId, "let me in").assertStatus(404).json().get("code").asString())
                .isEqualTo("channel_not_found");
        eve.browser().get("/api/v1/channels/" + channelId + "/messages").assertStatus(404);
    }

    @Test
    void removedMembersLoseAccessImmediately() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session bob = signUp("Bob");
        String serverId = joinServerOf(ana, bob, channelId);
        send(bob.browser(), channelId, "still here").assertStatus(201);

        ana.browser().delete("/api/v1/servers/" + serverId + "/members/" + bob.userId()).assertStatus(204);

        send(bob.browser(), channelId, "am I?").assertStatus(404);
        bob.browser().get("/api/v1/channels/" + channelId + "/messages").assertStatus(404);
    }

    private String joinServerOf(Session owner, Session joiner, String channelId) {
        String serverId = owner.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
        return serverId;
    }

    private static java.util.List<String> bodies(JsonNode page) {
        return page.get("messages").valueStream().map(m -> m.get("body").asString()).toList();
    }
}
