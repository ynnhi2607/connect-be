package com.connect.api.community;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class InviteTests extends IntegrationTest {

    private static String createServer(Session owner) {
        return owner.browser().post("/api/v1/servers", Map.of("name", "Invites"))
                .assertStatus(201).json().get("id").asString();
    }

    private static JsonNode createInvite(Session creator, String serverId, int maxUses) {
        return creator.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", maxUses)).assertStatus(201).json();
    }

    @Test
    void previewThenJoinAndRejoinWithoutConsumingAnotherUse() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner);
        JsonNode invite = createInvite(owner, serverId, 5);
        String token = invite.get("token").asString();
        Session guest = signUp("Guest");

        JsonNode preview = guest.browser().get("/api/v1/invites/" + token).assertStatus(200).json();
        assertThat(preview.get("serverName").asString()).isEqualTo("Invites");
        assertThat(preview.get("memberCount").asLong()).isEqualTo(1);
        assertThat(preview.get("alreadyMember").asBoolean()).isFalse();

        JsonNode first = guest.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200).json();
        JsonNode again = guest.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200).json();

        assertThat(first.get("alreadyMember").asBoolean()).isFalse();
        assertThat(again.get("alreadyMember").asBoolean()).isTrue();
        JsonNode listed = owner.browser().get("/api/v1/servers/" + serverId + "/invites").assertStatus(200).json();
        assertThat(listed.get(0).get("usedCount").asInt()).isEqualTo(1);
        assertThat(listed.get(0).has("token")).as("tokens are never listed").isFalse();
    }

    @Test
    void revokedAndMalformedInvitesAreIndistinguishable() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner);
        JsonNode invite = createInvite(owner, serverId, 0);
        owner.browser().delete("/api/v1/servers/" + serverId + "/invites/" + invite.get("id").asString())
                .assertStatus(204);
        Session guest = signUp("Guest");

        for (String token : List.of(invite.get("token").asString(), "not-a-real-token-123", "x")) {
            assertThat(guest.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(404).json()
                    .get("code").asString()).isEqualTo("invite_invalid");
        }
        guest.browser().get("/api/v1/servers/" + serverId).assertStatus(404);
    }

    @Test
    void membersCanInviteButOnlyModeratorsSeeAndRevokeInvites() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner);
        Session member = signUp("Member");
        ServerAndChannelTests.join(owner, member, serverId);

        JsonNode invite = createInvite(member, serverId, 1);

        member.browser().get("/api/v1/servers/" + serverId + "/invites").assertStatus(403);
        member.browser().delete("/api/v1/servers/" + serverId + "/invites/" + invite.get("id").asString())
                .assertStatus(403);
    }

    @Test
    void inviteLimitsAreValidated() {
        Session owner = signUp("Owner");
        String serverId = createServer(owner);

        owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 0, "maxUses", 0)).assertStatus(400);
        owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 1001)).assertStatus(400);
    }

    /**
     * T06: many people race for the last uses of a limited invite. The conditional UPDATE and the
     * CHECK constraint guarantee exactly {@code maxUses} joins, never more.
     */
    @Test
    void concurrentJoinsNeverOversubscribeAnInvite() throws Exception {
        int maxUses = 3;
        int contenders = 12;
        Session owner = signUp("Owner");
        String serverId = createServer(owner);
        String token = createInvite(owner, serverId, maxUses).get("token").asString();
        List<Session> guests = new ArrayList<>();
        for (int i = 0; i < contenders; i++) {
            guests.add(signUp("Guest" + i));
        }

        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        List<Integer> statuses = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Session guest : guests) {
                results.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return guest.browser().post("/api/v1/invites/" + token + "/join", null).status();
                }));
            }
            start.countDown();
            for (var result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
        }

        assertThat(statuses).filteredOn(status -> status == 200).hasSize(maxUses);
        assertThat(statuses).filteredOn(status -> status == 404).hasSize(contenders - maxUses);
        JsonNode server = owner.browser().get("/api/v1/servers/" + serverId).json();
        assertThat(server.get("memberCount").asLong()).isEqualTo(1 + maxUses);
        JsonNode invite = owner.browser().get("/api/v1/servers/" + serverId + "/invites").json().get(0);
        assertThat(invite.get("usedCount").asInt()).isEqualTo(maxUses);
    }
}
