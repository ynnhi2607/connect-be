package com.connect.api.community;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static com.connect.api.social.SocialTestSupport.befriend;
import static com.connect.api.social.SocialTestSupport.setRelationship;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestBrowser;
import com.connect.api.support.TestSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

class DirectMessageTests extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    private static TestBrowser.Response open(Session actor, Session other) {
        return actor.browser().post("/api/v1/dms", Map.of("userId", other.userId()));
    }

    private static String history(Session reader, String channelId) {
        return reader.browser().get("/api/v1/channels/" + channelId + "/messages").assertStatus(200)
                .json().get("messages").get(0).get("body").asString();
    }

    @Test
    void friendsOpenOneConversationAndChatThroughTheChannelApi() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);

        JsonNode created = open(ana, bob).assertStatus(201).json();
        String channelId = created.get("id").asString();
        assertThat(created.get("kind").asString()).isEqualTo("DM");
        assertThat(created.get("participants")).extracting(p -> p.get("displayName").asString())
                .containsExactlyInAnyOrder("Ana", "Bob");
        assertThat(open(bob, ana).assertStatus(200).json().get("id").asString())
                .as("one conversation per pair, from either side").isEqualTo(channelId);

        send(ana.browser(), channelId, "hi bob").assertStatus(201);
        assertThat(history(bob, channelId)).isEqualTo("hi bob");
        assertThat(bob.browser().get("/api/v1/dms").assertStatus(200).json())
                .extracting(dm -> dm.get("id").asString()).contains(channelId);
        assertThat(bob.browser().get("/api/v1/channels/" + channelId).assertStatus(200).json().get("serverId").isNull())
                .isTrue();
    }

    @Test
    void outsidersCannotReadOrWriteAConversation() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session eve = signUp("Eve");
        befriend(ana, bob);
        String channelId = open(ana, bob).assertStatus(201).json().get("id").asString();

        assertThat(eve.browser().get("/api/v1/channels/" + channelId + "/messages").status()).isEqualTo(404);
        assertThat(send(eve.browser(), channelId, "let me in").status()).isEqualTo(404);
        assertThat(eve.browser().get("/api/v1/dms/" + channelId).status()).isEqualTo(404);
    }

    @Test
    void strangersCannotStartAConversationButServerMatesCan() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        assertThat(open(ana, bob).assertStatus(403).json().get("code").asString()).isEqualTo("dm_not_allowed");

        String channelId = generalChannel(ana);
        String serverId = ana.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = ana.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        bob.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);

        open(bob, ana).assertStatus(201);
    }

    @Test
    void aBlockMakesTheConversationReadOnly() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);
        String channelId = open(ana, bob).assertStatus(201).json().get("id").asString();
        send(bob.browser(), channelId, "before the block").assertStatus(201);

        setRelationship(ana, bob, "BLOCKED").assertStatus(200);

        assertThat(send(bob.browser(), channelId, "after").assertStatus(403).json().get("code").asString())
                .isEqualTo("dm_blocked");
        assertThat(send(ana.browser(), channelId, "after").assertStatus(403).json().get("code").asString())
                .as("both directions").isEqualTo("dm_blocked");
        assertThat(history(bob, channelId)).as("still readable").isEqualTo("before the block");
        assertThat(open(bob, ana).assertStatus(200).json().get("id").asString()).isEqualTo(channelId);
    }

    @Test
    void concurrentOpensCreateOneConversation() throws Exception {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);
        var start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 12; i++) {
                Session actor = i % 2 == 0 ? ana : bob;
                Session other = i % 2 == 0 ? bob : ana;
                results.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return open(actor, other).json().get("id").asString();
                }));
            }
            start.countDown();
            Set<String> ids = new HashSet<>();
            for (Future<String> result : results) {
                ids.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(ids).hasSize(1);
        }
        assertThat(jdbc.sql("select count(*) from channel_participants where user_id = ?")
                .param(UUID.fromString(ana.userId())).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void groupsAreMadeOfFriendsAndOwnershipPassesOnWhenTheOwnerLeaves() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session cat = signUp("Cat");
        Session dan = signUp("Dan");
        befriend(ana, bob);
        befriend(ana, cat);

        assertThat(ana.browser().post("/api/v1/dms/groups", Map.of("userIds", List.of(bob.userId(), dan.userId())))
                .assertStatus(403).json().get("code").asString()).isEqualTo("not_friends");

        JsonNode group = ana.browser().post("/api/v1/dms/groups",
                Map.of("userIds", List.of(bob.userId(), cat.userId()), "name", "  Weekend  ")).assertStatus(201).json();
        String channelId = group.get("id").asString();
        assertThat(group.get("kind").asString()).isEqualTo("GROUP_DM");
        assertThat(group.get("name").asString()).isEqualTo("Weekend");
        assertThat(group.get("ownerId").asString()).isEqualTo(ana.userId());

        send(cat.browser(), channelId, "hello group").assertStatus(201);
        assertThat(history(bob, channelId)).isEqualTo("hello group");

        assertThat(bob.browser().delete("/api/v1/dms/" + channelId + "/participants/" + cat.userId())
                .assertStatus(403).json().get("code").asString()).isEqualTo("not_group_owner");

        ana.browser().delete("/api/v1/dms/" + channelId + "/participants/" + ana.userId()).assertStatus(204);
        assertThat(bob.browser().get("/api/v1/dms/" + channelId).assertStatus(200).json().get("ownerId").asString())
                .as("the longest-standing member").isIn(bob.userId(), cat.userId());
        assertThat(send(ana.browser(), channelId, "still here?").status()).isEqualTo(404);
    }

    @Test
    void removingAParticipantClosesTheirLiveSubscription() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session cat = signUp("Cat");
        befriend(ana, bob);
        befriend(ana, cat);
        String channelId = ana.browser().post("/api/v1/dms/groups",
                Map.of("userIds", List.of(bob.userId(), cat.userId()))).assertStatus(201).json().get("id").asString();

        try (TestSocket socket = TestSocket.connect(cat.browser())) {
            socket.subscribe(channelId);
            assertThat(socket.next("subscribed").get("channelId").asString()).isEqualTo(channelId);

            ana.browser().delete("/api/v1/dms/" + channelId + "/participants/" + cat.userId()).assertStatus(204);

            JsonNode unsubscribed = socket.next("unsubscribed");
            assertThat(unsubscribed.get("reason").asString()).isEqualTo("access_revoked");
        }
    }

    @Test
    void friendRequestsAndNewConversationsArriveAsLiveHints() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        try (TestSocket socket = TestSocket.connect(bob.browser())) {
            setRelationship(ana, bob, "FRIEND").assertStatus(200);
            assertThat(socket.next("hint").get("topic").asString()).isEqualTo("relationships");

            setRelationship(bob, ana, "FRIEND").assertStatus(200);
            String channelId = open(ana, bob).assertStatus(201).json().get("id").asString();
            assertThat(socket.next(frame -> "dms".equals(frame.path("topic").asString()), Duration.ofSeconds(10)))
                    .isNotNull();

            send(ana.browser(), channelId, "ping").assertStatus(201);
            assertThat(socket.next(frame -> "dms".equals(frame.path("topic").asString()), Duration.ofSeconds(10)))
                    .as("a new message in a conversation Bob has not opened").isNotNull();
        }
    }
}
