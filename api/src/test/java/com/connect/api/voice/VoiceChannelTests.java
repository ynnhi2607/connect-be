package com.connect.api.voice;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.connect.api.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Voice channels with the room service replaced by {@link FakeLiveKit}. Exit gate of phase 5b: members of
 * a server (any number) get tokens for the same room, and losing membership disconnects from voice.
 */
class VoiceChannelTests extends IntegrationTest {

    private static final String SECRET = "test-livekit-secret-0123456789abcdef";
    private static final FakeLiveKit LIVEKIT = new FakeLiveKit();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void voice(DynamicPropertyRegistry registry) {
        registry.add("app.voice.url", () -> "ws://voice.test");
        registry.add("app.voice.api-url", LIVEKIT::url);
        registry.add("app.voice.api-key", () -> "test-key");
        registry.add("app.voice.api-secret", () -> SECRET);
        registry.add("app.voice.audit-interval", () -> "500ms");
    }

    @AfterAll
    static void stopLiveKit() {
        LIVEKIT.close();
    }

    private static String serverOf(Session session, String channelId) {
        return session.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
    }

    private static String voiceChannel(Session owner, String serverId, String name) {
        return owner.browser().post("/api/v1/servers/" + serverId + "/channels", Map.of("name", name, "kind", "VOICE"))
                .assertStatus(201).json().get("id").asString();
    }

    private static void join(Session owner, Session joiner, String serverId) {
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    private static JsonNode claims(String jwt) {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static boolean signedWith(String jwt, String secret) {
        String[] parts = jwt.split("\\.");
        String expected = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(LiveKitTokens.hmac(secret, parts[0] + "." + parts[1]));
        return expected.equals(parts[2]);
    }

    @Test
    void everyMemberGetsATokenForTheSameRoomScopedToThemselves() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session cat = signUp("Cat");
        String serverId = serverOf(ana, generalChannel(ana));
        String lounge = voiceChannel(ana, serverId, "Lounge");
        join(ana, bob, serverId);
        join(ana, cat, serverId);

        List<JsonNode> joins = Stream.of(ana, bob, cat)
                .map(member -> member.browser().post("/api/v1/channels/" + lounge + "/voice/token", null)
                        .assertStatus(200).json())
                .toList();

        String room = "voice:" + serverId + ":" + lounge;
        for (int i = 0; i < joins.size(); i++) {
            JsonNode join = joins.get(i);
            String token = join.get("token").asString();
            JsonNode claims = claims(token);
            assertThat(join.get("url").asString()).isEqualTo("ws://voice.test");
            assertThat(join.get("room").asString()).isEqualTo(room);
            assertThat(signedWith(token, SECRET)).isTrue();
            assertThat(claims.get("iss").asString()).isEqualTo("test-key");
            assertThat(claims.get("sub").asString()).isEqualTo(List.of(ana, bob, cat).get(i).userId());
            assertThat(claims.get("video").get("room").asString()).isEqualTo(room);
            assertThat(claims.get("video").get("roomJoin").asBoolean()).isTrue();
            assertThat(claims.get("video").has("roomAdmin")).isFalse();
            assertThat(claims.get("exp").asLong() - claims.get("nbf").asLong()).isLessThanOrEqualTo(310);
        }
        assertThat(claims(joins.get(1).get("token").asString()).get("name").asString()).isEqualTo("Bob");
    }

    @Test
    void outsidersTextChannelsAndMessagesToVoiceChannelsAreRefused() {
        Session ana = signUp("Ana");
        Session eve = signUp("Eve");
        String general = generalChannel(ana);
        String serverId = serverOf(ana, general);
        String lounge = voiceChannel(ana, serverId, "lounge");

        assertThat(eve.browser().post("/api/v1/channels/" + lounge + "/voice/token", null).status()).isEqualTo(404);
        assertThat(ana.browser().post("/api/v1/channels/" + general + "/voice/token", null).assertStatus(409)
                .json().get("code").asString()).isEqualTo("not_a_voice_channel");
        assertThat(send(ana.browser(), lounge, "hello?").assertStatus(409).json().get("code").asString())
                .isEqualTo("not_a_text_channel");
        assertThat(ana.browser().delete("/api/v1/channels/" + general).assertStatus(409).json().get("code").asString())
                .as("the last text channel stays, even with a voice channel").isEqualTo("last_channel");
    }

    @Test
    void removingAMemberDisconnectsThemFromVoiceAndDeletingTheChannelClosesItsRoom() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String serverId = serverOf(ana, generalChannel(ana));
        String lounge = voiceChannel(ana, serverId, "lounge");
        join(ana, bob, serverId);
        String room = "voice:" + serverId + ":" + lounge;
        LIVEKIT.put(room, ana.userId(), bob.userId());

        ana.browser().delete("/api/v1/servers/" + serverId + "/members/" + bob.userId()).assertStatus(204);

        await().atMost(TIMEOUT).until(() -> !LIVEKIT.participants(room).contains(bob.userId()));
        assertThat(LIVEKIT.calls("RemoveParticipant")).anySatisfy(call -> {
            assertThat(call.body().get("room").asString()).isEqualTo(room);
            assertThat(call.body().get("identity").asString()).isEqualTo(bob.userId());
            assertThat(claims(call.authorization().substring("Bearer ".length())).get("video").get("roomAdmin")
                    .asBoolean()).isTrue();
        });
        assertThat(LIVEKIT.participants(room)).containsExactly(ana.userId());

        ana.browser().delete("/api/v1/channels/" + lounge).assertStatus(204);
        await().atMost(TIMEOUT).until(() -> LIVEKIT.calls("DeleteRoom").stream()
                .anyMatch(call -> call.body().get("room").asString().equals(room)));
    }

    /** Someone in a room who is not (or no longer) a member, however they got there, is removed. */
    @Test
    void theAuditRemovesParticipantsWhoAreNotMembers() {
        Session ana = signUp("Ana");
        Session eve = signUp("Eve");
        String serverId = serverOf(ana, generalChannel(ana));
        String lounge = voiceChannel(ana, serverId, "lounge");
        String room = "voice:" + serverId + ":" + lounge;

        LIVEKIT.put(room, ana.userId(), eve.userId());

        await().atMost(TIMEOUT).until(() -> LIVEKIT.participants(room).equals(List.of(ana.userId())));
    }

    @Test
    void membersSeeWhoIsInEachVoiceChannel() {
        Session ana = signUp("Ana");
        String serverId = serverOf(ana, generalChannel(ana));
        String lounge = voiceChannel(ana, serverId, "lounge");
        voiceChannel(ana, serverId, "empty-room");
        LIVEKIT.put("voice:" + serverId + ":" + lounge, ana.userId());

        JsonNode states = ana.browser().get("/api/v1/servers/" + serverId + "/voice-states").assertStatus(200).json();

        assertThat(states).hasSize(1);
        assertThat(states.get(0).get("channelId").asString()).isEqualTo(lounge);
        assertThat(states.get(0).get("participants").get(0).get("userId").asString()).isEqualTo(ana.userId());
        assertThat(new String(Base64.getUrlDecoder().decode(
                LIVEKIT.calls("ListRooms").getLast().authorization().split("\\.")[1]), StandardCharsets.UTF_8))
                .contains("roomList");
    }
}
