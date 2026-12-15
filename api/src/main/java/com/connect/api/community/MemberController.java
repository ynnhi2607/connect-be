package com.connect.api.community;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.MemberService;
import com.connect.core.community.dto.MemberView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/servers/{serverId}/members")
@Tag(name = "Members")
class MemberController {

    private final MemberService members;

    MemberController(MemberService members) {
        this.members = members;
    }

    @GetMapping
    @Operation(summary = "Members of a server with their roles")
    List<MemberView> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        return members.list(user.id(), serverId);
    }

    @PatchMapping("/{userId}")
    @Operation(summary = "Make a member a moderator or a plain member (owner only)")
    MemberView changeRole(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId,
            @PathVariable UUID userId, @Valid @RequestBody CommunityRequests.RoleChange body) {
        return members.changeRole(user.id(), serverId, userId, body.role());
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a member with a lower role (owner or moderator)")
    void remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId, @PathVariable UUID userId) {
        members.remove(user.id(), serverId, userId);
    }
}
