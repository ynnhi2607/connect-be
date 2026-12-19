package com.connect.api.realtime;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static com.connect.api.social.SocialTestSupport.befriend;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PresenceTypingActivityTests extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration QUIET = Duration.ofMillis(700);

    private static boolean is(JsonNode frame, String type) {
        return type.equals(frame.path("type").asString());
    }

    private static String serverOf(Session session, String channelId) {
        return session.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
    }

    private static void join(Session owner, Session joiner, String channelId) {
        String token = owner.browser().post("/api/v1/servers/" + serverOf(owner, channelId) + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    @Test
    void friendsSeeEachOtherComeOnlineAndGoOffline() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session stranger = signUp("Stranger");
        befriend(ana, bob);

        try (TestSocket anaSocket = TestSocket.connect(ana.browser())) {
            anaSocket.send(Map.of("type", "watch", "users", List.of(bob.userId(), stranger.userId())));
            JsonNode watching = anaSocket.next("watching");
            assertThat(watching.get("presence")).hasSize(1).as("strangers are filtered out");
            assertThat(watching.get("presence").get(0).get("userId").asString()).isEqualTo(bob.userId());
            assertThat(watching.get("presence").get(0).get("status").asString()).isEqualTo("offline");

            TestSocket bobSocket = TestSocket.connect(bob.browser());
            JsonNode online = anaSocket.next(frame -> is(frame, "presence"), TIMEOUT);
            assertThat(online.get("userId").asString()).isEqualTo(bob.userId());
            assertThat(online.get("status").asString()).isEqualTo("online");

            bobSocket.close();
            JsonNode offline = anaSocket.next(frame -> is(frame, "presence"), TIMEOUT);
            assertThat(offline.get("status").asString()).isEqualTo("offline");
        }
    }

    @Test
    void aSecondTabKeepsTheUserOnline() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        befriend(ana, bob);
        try (TestSocket anaSocket = TestSocket.connect(ana.browser());
                TestSocket bobFirst = TestSocket.connect(bob.browser())) {
            anaSocket.send(Map.of("type", "watch", "users", List.of(bob.userId())));
            assertThat(anaSocket.next("watching").get("presence").get(0).get("status").asString()).isEqualTo("online");

            TestSocket bobSecond = TestSocket.connect(bob.browser());
            bobSecond.close();

            assertThat(anaSocket.drain(QUIET)).noneMatch(frame -> is(frame, "presence"));
        }
    }

    @Test
    void typingReachesOtherSubscribersOnlyAndIsThrottled() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = generalChannel(ana);
        join(ana, bob, channelId);
        try (TestSocket anaSocket = TestSocket.connect(ana.browser());
                TestSocket bobSocket = TestSocket.connect(bob.browser())) {
            anaSocket.subscribe(channelId);
            anaSocket.next("subscribed");
            bobSocket.subscribe(channelId);
            bobSocket.next("subscribed");

            bobSocket.send(Map.of("type", "typing", "channelId", channelId));
            JsonNode typing = anaSocket.next(frame -> is(frame, "typing"), TIMEOUT);
            assertThat(typing.get("userId").asString()).isEqualTo(bob.userId());
            assertThat(typing.get("displayName").asString()).isEqualTo("Bob");
            assertThat(bobSocket.drain(QUIET)).as("not echoed to the typist").noneMatch(frame -> is(frame, "typing"));

            bobSocket.send(Map.of("type", "typing", "channelId", channelId));
            assertThat(anaSocket.drain(QUIET)).as("throttled").noneMatch(frame -> is(frame, "typing"));
        }
    }

    @Test
    void watchersOfAServerHearAboutNewMessagesInChannelsTheyAreNotIn() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session eve = signUp("Eve");
        String channelId = generalChannel(ana);
        String serverId = serverOf(ana, channelId);
        join(ana, bob, channelId);

        try (TestSocket bobSocket = TestSocket.connect(bob.browser());
                TestSocket eveSocket = TestSocket.connect(eve.browser())) {
            bobSocket.send(Map.of("type", "watch", "servers", List.of(serverId)));
            assertThat(bobSocket.next("watching").get("servers")).hasSize(1);
            eveSocket.send(Map.of("type", "watch", "servers", List.of(serverId)));
            assertThat(eveSocket.next("watching").get("servers")).as("not a member").isEmpty();

            send(ana.browser(), channelId, "anyone?").assertStatus(201);

            JsonNode activity = bobSocket.next(frame -> is(frame, "activity"), TIMEOUT);
            assertThat(activity.get("serverId").asString()).isEqualTo(serverId);
            assertThat(activity.get("channelId").asString()).isEqualTo(channelId);
            assertThat(eveSocket.drain(QUIET)).noneMatch(frame -> is(frame, "activity"));
        }
    }
}
