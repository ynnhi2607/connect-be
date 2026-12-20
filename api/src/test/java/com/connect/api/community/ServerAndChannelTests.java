package com.connect.api.community;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ServerAndChannelTests extends IntegrationTest {

    private static String createServer(Session owner, String name) {
        return owner.browser().post("/api/v1/servers", Map.of("name", name))
                .assertStatus(201).json().get("id").asString();
    }

    @Test
    void creatingAServerMakesTheCallerOwnerWithAGeneralChannel() {
        Session owner = signUp("Owner");

        JsonNode server = owner.browser().post("/api/v1/servers", Map.of("name", "  Rust Vietnam  "))
                .assertStatus(201).json();

        assertThat(server.get("name").asString()).isEqualTo("Rust Vietnam");
        assertThat(server.get("myRole").asString()).isEqualTo("OWNER");
        assertThat(server.get("ownerId").asString()).isEqualTo(owner.userId());
        assertThat(server.get("memberCount").asLong()).isEqualTo(1);
        assertThat(server.get("channels").valueStream().map(c -> c.get("name").asString())).containsExactly("general");

        JsonNode mine = owner.browser().get("/api/v1/servers").assertStatus(200).json();
        assertThat(mine.valueStream().map(s -> s.get("id").asString())).contains(server.get("id").asString());
    }

    @Test
    void outsidersCannotSeeThatAServerOrChannelExists() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner, "Private club");
        String channelId = owner.browser().get("/api/v1/servers/" + serverId).json()
                .get("channels").get(0).get("id").asString();
        Session outsider = signUp("Outsider");

        assertThat(outsider.browser().get("/api/v1/servers/" + serverId).assertStatus(404).json()
                .get("code").asString()).isEqualTo("server_not_found");
        outsider.browser().get("/api/v1/servers/" + serverId + "/channels").assertStatus(404);
        outsider.browser().get("/api/v1/servers/" + serverId + "/members").assertStatus(404);
        assertThat(outsider.browser().get("/api/v1/channels/" + channelId).assertStatus(404).json()
                .get("code").asString()).isEqualTo("channel_not_found");
        outsider.browser().post("/api/v1/servers/" + serverId + "/channels", Map.of("name", "x")).assertStatus(404);
        outsider.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(404);
    }

    @Test
    void channelNamesAreNormalisedAndUniquePerServer() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner, "Names");
        String channels = "/api/v1/servers/" + serverId + "/channels";

        JsonNode created = owner.browser().post(channels, Map.of("name", "  Off   Topic ")).assertStatus(201).json();
        assertThat(created.get("name").asString()).isEqualTo("off-topic");
        assertThat(created.get("position").asInt()).isEqualTo(1);

        assertThat(owner.browser().post(channels, Map.of("name", "OFF topic")).assertStatus(409).json()
                .get("code").asString()).isEqualTo("channel_name_taken");
        assertThat(owner.browser().post(channels, Map.of("name", "!!!")).assertStatus(422).json()
                .get("code").asString()).isEqualTo("invalid_channel_name");

        JsonNode renamed = owner.browser().patch("/api/v1/channels/" + created.get("id").asString(),
                Map.of("name", "Random")).assertStatus(200).json();
        assertThat(renamed.get("name").asString()).isEqualTo("random");
    }

    @Test
    void theLastChannelCannotBeDeleted() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner, "Keep one");
        String general = owner.browser().get("/api/v1/servers/" + serverId).json()
                .get("channels").get(0).get("id").asString();

        assertThat(owner.browser().delete("/api/v1/channels/" + general).assertStatus(409).json()
                .get("code").asString()).isEqualTo("last_channel");

        String extra = owner.browser().post("/api/v1/servers/" + serverId + "/channels", Map.of("name", "extra"))
                .assertStatus(201).json().get("id").asString();
        owner.browser().delete("/api/v1/channels/" + general).assertStatus(204);
        assertThat(owner.browser().get("/api/v1/servers/" + serverId + "/channels").json()
                .valueStream().map(c -> c.get("id").asString())).containsExactly(extra);
    }

    @Test
    void onlyTheOwnerRenamesOrDeletesTheServer() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner, "Owned");
        Session member = signUp("Member");
        join(owner, member, serverId);

        member.browser().patch("/api/v1/servers/" + serverId, Map.of("name", "Hijacked")).assertStatus(403);
        member.browser().delete("/api/v1/servers/" + serverId).assertStatus(403);

        owner.browser().patch("/api/v1/servers/" + serverId, Map.of("name", "Renamed")).assertStatus(200);
        owner.browser().delete("/api/v1/servers/" + serverId).assertStatus(204);
        member.browser().get("/api/v1/servers/" + serverId).assertStatus(404);
    }

    static void join(Session owner, Session joiner, String serverId) {
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }
}
