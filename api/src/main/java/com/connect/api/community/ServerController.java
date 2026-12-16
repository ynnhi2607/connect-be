package com.connect.api.community;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.ServerService;
import com.connect.core.community.dto.ServerDetail;
import com.connect.core.community.dto.ServerSummary;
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
@Tag(name = "Servers")
class ServerController {

    private final ServerService servers;

    ServerController(ServerService servers) {
        this.servers = servers;
    }

    @GetMapping("/servers")
    @Operation(summary = "Servers the caller belongs to")
    List<ServerSummary> listMine(@AuthenticationPrincipal CurrentUser user) {
        return servers.listMine(user.id());
    }

    @PostMapping("/servers")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a server; the caller becomes its owner and a #general channel is created")
    ServerDetail create(@AuthenticationPrincipal CurrentUser user,
            @Valid @RequestBody CommunityRequests.ServerName body) {
        return servers.create(user.id(), body.name());
    }

    @GetMapping("/servers/{serverId}")
    @Operation(summary = "Server with its channels; 404 for non-members")
    ServerDetail get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        return servers.get(user.id(), serverId);
    }

    @PatchMapping("/servers/{serverId}")
    @Operation(summary = "Rename a server (owner only)")
    ServerDetail rename(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId,
            @Valid @RequestBody CommunityRequests.ServerName body) {
        return servers.rename(user.id(), serverId, body.name());
    }

    @DeleteMapping("/servers/{serverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a server with all its channels and invites (owner only)")
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        servers.delete(user.id(), serverId);
    }

    @DeleteMapping("/me/servers/{serverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Leave a server (not allowed for the owner)")
    void leave(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        servers.leave(user.id(), serverId);
    }
}
