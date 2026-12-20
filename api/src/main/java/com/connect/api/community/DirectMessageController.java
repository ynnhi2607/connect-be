package com.connect.api.community;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.DirectMessageService;
import com.connect.core.community.dto.DirectChannelView;
import com.connect.api.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Direct message conversations. Their messages use the channel endpoints
 * ({@code /api/v1/channels/{id}/messages}, events, head) and the realtime protocol with the same id.
 */
@RestController
@RequestMapping("/api/v1/dms")
@Tag(name = "Direct messages")
class DirectMessageController {

    private final DirectMessageService directMessages;

    DirectMessageController(DirectMessageService directMessages) {
        this.directMessages = directMessages;
    }

    record OpenDirect(@NotNull UUID userId) {
    }

    record CreateGroup(@NotNull @Size(min = 2, max = 9) List<@NotNull UUID> userIds,
            @Schema(types = {"string", "null"}, description = "Optional group name") @Size(max = 100) String name) {
    }

    record GroupName(@Schema(types = {"string", "null"}, description = "New name; empty or null clears it")
            @Size(max = 100) String name) {
    }

    @GetMapping
    @Operation(summary = "The caller's conversations, most recently active first")
    List<DirectChannelView> list(@AuthenticationPrincipal CurrentUser user) {
        return directMessages.list(user.id());
    }

    @PostMapping
    @RateLimited("social")
    @Operation(summary = """
            Open the 1:1 conversation with a user (friends or people sharing a server, no block). \
            201 when created, 200 when it already existed""")
    ResponseEntity<DirectChannelView> open(@AuthenticationPrincipal CurrentUser user,
            @Valid @RequestBody OpenDirect body) {
        DirectMessageService.Opened opened = directMessages.open(user.id(), body.userId());
        return ResponseEntity.status(opened.created() ? HttpStatus.CREATED : HttpStatus.OK).body(opened.channel());
    }

    @PostMapping("/groups")
    @RateLimited("social")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a group conversation with 2 to 9 of the caller's friends")
    DirectChannelView createGroup(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody CreateGroup body) {
        return directMessages.createGroup(user.id(), body.userIds(), body.name());
    }

    @GetMapping("/{channelId}")
    @Operation(summary = "One of the caller's conversations")
    DirectChannelView get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId) {
        return directMessages.get(user.id(), channelId);
    }

    @PatchMapping("/{channelId}")
    @Operation(summary = "Rename a group conversation (any member); an empty name clears it")
    DirectChannelView rename(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @Valid @RequestBody GroupName body) {
        return directMessages.rename(user.id(), channelId, body.name());
    }

    @PutMapping("/{channelId}/participants/{userId}")
    @Operation(summary = "Add one of the caller's friends to a group conversation (at most 10 people)")
    DirectChannelView addParticipant(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @PathVariable UUID userId) {
        return directMessages.addParticipant(user.id(), channelId, userId);
    }

    @DeleteMapping("/{channelId}/participants/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Leave a group conversation (your own id) or, as its owner, remove someone")
    void removeParticipant(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @PathVariable UUID userId) {
        directMessages.removeParticipant(user.id(), channelId, userId);
    }
}
