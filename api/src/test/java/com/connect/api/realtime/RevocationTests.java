package com.connect.api.realtime;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Spec T14: access checks and revocation, including a revocation whose broadcast was lost. */
class RevocationTests extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    private static String serverOf(Session session, String channelId) {
        return session.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
    }

    private static void join(Session owner, Session joiner, String channelId) {
        String token = owner.browser().post("/api/v1/servers/" + serverOf(owner, channelId) + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    @Test
    void outsidersAreDeniedHistoryEventsHeadAndSubscriptions() {
        Session ana = signUp("Ana");
        Session eve = signUp("Eve");
        String channelId = generalChannel(ana);
        send(ana.browser(), channelId, "private").assertStatus(201);

        for (String path : List.of("/messages", "/events?after=0", "/head")) {
            assertThat(eve.browser().get("/api/v1/channels/" + channelId + path).status()).as(path).isEqualTo(404);
        }
        try (TestSocket socket = TestSocket.connect(eve.browser())) {
            socket.subscribe(channelId);
            assertThat(socket.next("error").get("code").asString()).isEqualTo("channel_not_found");
        }
    }

    @Test
    void aDemotedModeratorLosesModerationImmediately() {
        Session owner = signUp("Owner");
        Session mod = signUp("Mod");
        String channelId = generalChannel(owner);
        String serverId = serverOf(owner, channelId);
        join(owner, mod, channelId);
        owner.browser().patch("/api/v1/servers/" + serverId + "/members/" + mod.userId(), Map.of("role", "MODERATOR"))
                .assertStatus(200);
        String first = send(owner.browser(), channelId, "first").assertStatus(201).json().get("id").asString();
        String second = send(owner.browser(), channelId, "second").assertStatus(201).json().get("id").asString();
        deleteMessage(mod, channelId, first).assertStatus(200);

        owner.browser().patch("/api/v1/servers/" + serverId + "/members/" + mod.userId(), Map.of("role", "MEMBER"))
                .assertStatus(200);

        assertThat(deleteMessage(mod, channelId, second).assertStatus(403).json().get("code").asString())
                .isEqualTo("cannot_delete_message");
    }

    /**
     * The revocation broadcast is lost (here: the membership row disappears without any event, as if
     * relay:control dropped the message). The periodic audit still ends the stale subscription within one
     * interval (500 ms in tests), so the bound on staleness does not depend on Pub/Sub.
     */
    @Test
    void aStaleSubscriptionIsClosedEvenIfTheRevocationBroadcastWasLost() {
        Session owner = signUp("Owner");
        Session bob = signUp("Bob");
        String channelId = generalChannel(owner);
        String serverId = serverOf(owner, channelId);
        join(owner, bob, channelId);

        try (TestSocket socket = TestSocket.connect(bob.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");
            socket.send(Map.of("type", "watch", "servers", List.of(serverId)));
            assertThat(socket.next("watching").get("servers")).hasSize(1);

            jdbc.sql("delete from server_members where server_id = ? and user_id = ?")
                    .params(UUID.fromString(serverId), UUID.fromString(bob.userId())).update();

            JsonNode closed = socket.next(frame -> "unsubscribed".equals(frame.path("type").asString()),
                    Duration.ofSeconds(5));
            assertThat(closed.get("reason").asString()).isEqualTo("access_revoked");

            send(owner.browser(), channelId, "after the revocation").assertStatus(201);
            assertThat(socket.drain(Duration.ofMillis(800)))
                    .as("neither events nor activity reach the removed member")
                    .noneMatch(frame -> List.of("event", "activity").contains(frame.path("type").asString()));
        }
    }

    private static com.connect.api.support.TestBrowser.Response deleteMessage(Session actor, String channelId,
            String messageId) {
        return actor.browser().exchange("DELETE", "/api/v1/channels/" + channelId + "/messages/" + messageId, null,
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }
}
