package com.connect.api.notification;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static com.connect.api.social.SocialTestSupport.befriend;
import static com.connect.api.social.SocialTestSupport.username;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.connect.api.support.ArmedFaults;
import com.connect.api.support.IntegrationTest;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

class UnreadAndMentionTests extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ArmedFaults faults;

    private static void join(Session owner, Session joiner, String channelId) {
        String serverId = owner.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    private static Optional<JsonNode> unread(Session session, String channelId) {
        JsonNode all = session.browser().get("/api/v1/me/unread").assertStatus(200).json();
        return StreamSupport.stream(all.spliterator(), false)
                .filter(entry -> entry.get("channelId").asString().equals(channelId))
                .findFirst();
    }

    private static JsonNode markRead(Session session, String channelId, long seq) {
        return session.browser().exchange("PUT", "/api/v1/channels/" + channelId + "/read-state",
                Map.of("lastReadSeq", Long.toString(seq)), Map.of()).assertStatus(200).json();
    }

    @Test
    void unreadCountsFollowTheReadPositionWhichOnlyMovesForwardAndStopsAtTheHead() throws Exception {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = generalChannel(ana);
        send(ana.browser(), channelId, "before bob joined").assertStatus(201);
        Thread.sleep(5);
        join(ana, bob, channelId);
        for (int i = 0; i < 3; i++) {
            send(ana.browser(), channelId, "hello " + i).assertStatus(201);
        }
        send(bob.browser(), channelId, "my own message").assertStatus(201);

        JsonNode entry = unread(bob, channelId).orElseThrow();
        assertThat(entry.get("unreadCount").asInt())
                .as("not history from before joining, not my own messages").isEqualTo(3);
        assertThat(entry.get("serverId").isNull()).isFalse();
        assertThat(unread(ana, channelId).orElseThrow().get("unreadCount").asInt()).isEqualTo(1);

        assertThat(markRead(bob, channelId, 3).get("lastReadSeq").asString()).isEqualTo("3");
        assertThat(unread(bob, channelId).orElseThrow().get("unreadCount").asInt()).isEqualTo(1);
        assertThat(markRead(bob, channelId, 1).get("lastReadSeq").asString())
                .as("a stale request never moves the position back").isEqualTo("3");

        assertThat(markRead(bob, channelId, 999).get("lastReadSeq").asString())
                .as("capped at the channel head").isEqualTo("5");
        assertThat(unread(bob, channelId)).isEmpty();
    }

    @Test
    void outsidersCannotTouchTheReadStateOfAChannel() {
        Session ana = signUp("Ana");
        Session eve = signUp("Eve");
        String channelId = generalChannel(ana);
        assertThat(eve.browser().exchange("PUT", "/api/v1/channels/" + channelId + "/read-state",
                Map.of("lastReadSeq", "1"), Map.of()).status()).isEqualTo(404);
    }

    @Test
    void directMessagesCountAsUnreadForTheOtherPerson() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);
        String dmId = ana.browser().post("/api/v1/dms", Map.of("userId", bob.userId())).assertStatus(201)
                .json().get("id").asString();
        send(ana.browser(), dmId, "psst").assertStatus(201);

        JsonNode entry = unread(bob, dmId).orElseThrow();
        assertThat(entry.get("unreadCount").asInt()).isEqualTo(1);
        assertThat(entry.get("serverId").isNull()).isTrue();
    }

    @Test
    void mentionsNotifyOnlyPeopleWhoCanReadTheChannel() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session eve = signUp("Eve");
        String channelId = generalChannel(ana);
        join(ana, bob, channelId);

        send(ana.browser(), channelId, "hey @" + username(bob) + ", @" + username(eve) + " and @" + username(ana) + "!")
                .assertStatus(201);

        await().atMost(TIMEOUT).until(() -> unread(bob, channelId).map(e -> e.get("mentionCount").asInt()).orElse(0) == 1);
        JsonNode page = bob.browser().get("/api/v1/me/notifications").assertStatus(200).json();
        assertThat(page.get("unreadCount").asInt()).isEqualTo(1);
        JsonNode mention = page.get("notifications").get(0);
        assertThat(mention.get("kind").asString()).isEqualTo("MENTION");
        assertThat(mention.get("actor").get("displayName").asString()).isEqualTo("Ana");
        assertThat(mention.get("excerpt").asString()).startsWith("hey @");
        assertThat(mention.get("read").asBoolean()).isFalse();

        assertThat(count("select count(*) from notifications where user_id = ?", eve.userId()))
                .as("not a member, never notified").isZero();
        assertThat(count("select count(*) from notifications where user_id = ?", ana.userId()))
                .as("no self-mentions").isZero();

        markRead(bob, channelId, Long.parseLong(mention.get("seq").asString()));
        assertThat(bob.browser().get("/api/v1/me/notifications").json().get("unreadCount").asInt())
                .as("reading the channel reads its mentions").isZero();
    }

    @Test
    void aRedeliveredEventDoesNotNotifyTwice() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = generalChannel(ana);
        join(ana, bob, channelId);
        faults.crashOnceAfterPublish(UUID.fromString(channelId));

        send(ana.browser(), channelId, "@" + username(bob) + " ping").assertStatus(201);

        await().atMost(TIMEOUT).until(() -> jdbc.sql("""
                        select count(*) from outbox where channel_id = ? and published_at is null""")
                .param(UUID.fromString(channelId)).query(Long.class).single() == 0);
        assertThat(count("select count(*) from notifications where user_id = ?", bob.userId())).isEqualTo(1);
    }

    @Test
    void markingEverythingReadClearsTheInbox() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = generalChannel(ana);
        join(ana, bob, channelId);
        send(ana.browser(), channelId, "@" + username(bob)).assertStatus(201);
        await().atMost(TIMEOUT).until(() -> count("select count(*) from notifications where user_id = ?",
                bob.userId()) == 1);

        bob.browser().post("/api/v1/me/notifications/read", null).assertStatus(204);

        assertThat(bob.browser().get("/api/v1/me/notifications").json().get("unreadCount").asInt()).isZero();
    }

    private long count(String sql, String userId) {
        return jdbc.sql(sql).param(UUID.fromString(userId)).query(Long.class).single();
    }
}
