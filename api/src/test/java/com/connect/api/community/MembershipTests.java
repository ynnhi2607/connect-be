package com.connect.api.community;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MembershipTests extends IntegrationTest {

    private Session owner;
    private Session moderator;
    private Session member;
    private String serverId;

    @BeforeEach
    void setUp() {
        owner = signUp("Owner");
        moderator = signUp("Moderator");
        member = signUp("Member");
        serverId = owner.browser().post("/api/v1/servers", Map.of("name", "Roles"))
                .assertStatus(201).json().get("id").asString();
        ServerAndChannelTests.join(owner, moderator, serverId);
        ServerAndChannelTests.join(owner, member, serverId);
        owner.browser().patch(members() + "/" + moderator.userId(), Map.of("role", "MODERATOR")).assertStatus(200);
    }

    private String members() {
        return "/api/v1/servers/" + serverId + "/members";
    }

    @Test
    void membersAreListedWithDisplayNamesAndRoles() {
        JsonNode list = member.browser().get(members()).assertStatus(200).json();

        assertThat(list.valueStream().map(m -> m.get("displayName").asString() + ":" + m.get("role").asString()))
                .containsExactly("Owner:OWNER", "Moderator:MODERATOR", "Member:MEMBER");
    }

    @Test
    void moderatorsManageChannelsButMembersCannot() {
        String channels = "/api/v1/servers/" + serverId + "/channels";

        assertThat(member.browser().post(channels, Map.of("name", "nope")).assertStatus(403).json()
                .get("code").asString()).isEqualTo("insufficient_role");
        moderator.browser().post(channels, Map.of("name", "announcements")).assertStatus(201);
    }

    @Test
    void removalRequiresAStrictlyHigherRole() {
        member.browser().delete(members() + "/" + moderator.userId()).assertStatus(403);
        moderator.browser().delete(members() + "/" + owner.userId()).assertStatus(403);

        moderator.browser().delete(members() + "/" + member.userId()).assertStatus(204);
        member.browser().get("/api/v1/servers/" + serverId).assertStatus(404);

        owner.browser().delete(members() + "/" + moderator.userId()).assertStatus(204);
    }

    @Test
    void onlyTheOwnerChangesRolesAndOwnershipCannotBeAssigned() {
        moderator.browser().patch(members() + "/" + member.userId(), Map.of("role", "MODERATOR")).assertStatus(403);
        assertThat(owner.browser().patch(members() + "/" + member.userId(), Map.of("role", "OWNER"))
                .assertStatus(409).json().get("code").asString()).isEqualTo("cannot_change_owner_role");
        owner.browser().patch(members() + "/" + owner.userId(), Map.of("role", "MEMBER")).assertStatus(409);
    }

    @Test
    void membersCanLeaveButTheOwnerCannot() {
        member.browser().delete("/api/v1/me/servers/" + serverId).assertStatus(204);
        member.browser().get("/api/v1/servers/" + serverId).assertStatus(404);

        assertThat(owner.browser().delete("/api/v1/me/servers/" + serverId).assertStatus(409).json()
                .get("code").asString()).isEqualTo("owner_cannot_leave");
    }

    @Test
    void nobodyRemovesThemselves() {
        assertThat(owner.browser().delete(members() + "/" + owner.userId()).assertStatus(409).json()
                .get("code").asString()).isEqualTo("cannot_remove_self");
    }
}
