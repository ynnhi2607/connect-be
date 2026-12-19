package com.connect.api.community;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.ChannelKind;
import com.connect.core.community.ChannelService;
import com.connect.core.community.dto.ChannelView;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Channels")
class ChannelController {

    private final ChannelService channels;

    ChannelController(ChannelService channels) {
        this.channels = channels;
    }

    @GetMapping("/servers/{serverId}/channels")
    @Operation(summary = "Channels of a server, ordered by position")
    List<ChannelView> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        return channels.list(user.id(), serverId);
    }

    @PostMapping("/servers/{serverId}/channels")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a text or voice channel (owner or moderator). Names are normalised Discord-style")
    ChannelView create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId,
            @Valid @RequestBody CommunityRequests.CreateChannel body) {
        return channels.create(user.id(), serverId, body.name(), body.kind() == null ? ChannelKind.TEXT : body.kind());
    }

    @GetMapping("/channels/{channelId}")
    @Operation(summary = "A channel the caller can read")
    ChannelView get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId) {
        return channels.get(user.id(), channelId);
    }

    @PatchMapping("/channels/{channelId}")
    @Operation(summary = "Rename a channel (owner or moderator)")
    ChannelView rename(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @Valid @RequestBody CommunityRequests.ChannelName body) {
        return channels.rename(user.id(), channelId, body.name());
    }

    @DeleteMapping("/channels/{channelId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a channel (owner or moderator); the last channel cannot be deleted")
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId) {
        channels.delete(user.id(), channelId);
    }
}
