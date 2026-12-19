package com.connect.api.community;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.InviteService;
import com.connect.core.community.dto.InviteDtos.CreatedInvite;
import com.connect.core.community.dto.InviteDtos.InvitePreview;
import com.connect.core.community.dto.InviteDtos.InviteView;
import com.connect.core.community.dto.InviteDtos.JoinResult;
import com.connect.api.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Invites")
class InviteController {

    private final InviteService invites;

    InviteController(InviteService invites) {
        this.invites = invites;
    }

    @PostMapping("/servers/{serverId}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an invite link (any member). The token is returned only once")
    CreatedInvite create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId,
            @Valid @RequestBody CommunityRequests.CreateInvite body) {
        return invites.create(user.id(), serverId, Duration.ofHours(body.expiresInHours()), body.maxUses());
    }

    @GetMapping("/servers/{serverId}/invites")
    @Operation(summary = "Invites of a server without their tokens (owner or moderator)")
    List<InviteView> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        return invites.list(user.id(), serverId);
    }

    @DeleteMapping("/servers/{serverId}/invites/{inviteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revoke an invite (owner or moderator)")
    void revoke(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId,
            @PathVariable UUID inviteId) {
        invites.revoke(user.id(), serverId, inviteId);
    }

    @GetMapping("/invites/{token}")
    @Operation(summary = "Preview the server behind an invite link")
    InvitePreview preview(@AuthenticationPrincipal CurrentUser user, @PathVariable String token) {
        return invites.preview(user.id(), token);
    }

    @PostMapping("/invites/{token}/join")
    @RateLimited("invite-join")
    @Operation(summary = "Join through an invite; joining a server you already belong to consumes no use")
    JoinResult join(@AuthenticationPrincipal CurrentUser user, @PathVariable String token) {
        return invites.join(user.id(), token);
    }
}
