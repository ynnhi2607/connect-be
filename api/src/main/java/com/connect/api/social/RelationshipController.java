package com.connect.api.social;

import com.connect.api.security.CurrentUser;
import com.connect.core.social.RelationshipService;
import com.connect.core.social.dto.RelationshipView;
import com.connect.api.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Relationships with other users, modelled as one resource per other user: PUT sets the desired
 * relationship (friend or blocked), DELETE clears whatever the caller has with them.
 */
@RestController
@RequestMapping("/api/v1/relationships")
@Tag(name = "Relationships")
class RelationshipController {

    private final RelationshipService relationships;

    RelationshipController(RelationshipService relationships) {
        this.relationships = relationships;
    }

    /** @param username with or without a leading {@code @} */
    record FriendRequest(@NotBlank @Size(max = 33) String username) {
    }

    enum DesiredRelationship { FRIEND, BLOCKED }

    record SetRelationship(@NotNull DesiredRelationship type) {
    }

    @GetMapping
    @Operation(summary = "Friends, pending requests both ways and the caller's blocks, newest first")
    List<RelationshipView> list(@AuthenticationPrincipal CurrentUser user) {
        return relationships.list(user.id());
    }

    @PostMapping
    @RateLimited("social")
    @Operation(summary = "Send a friend request by username (accepts theirs if they already asked you)")
    RelationshipView request(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody FriendRequest body) {
        return relationships.requestByUsername(user.id(), body.username());
    }

    @PutMapping("/{userId}")
    @RateLimited("social")
    @Operation(summary = """
            FRIEND: send a friend request or accept theirs (returns OUTGOING or FRIEND). BLOCKED: block them, \
            which ends the friendship and pending requests. Idempotent.""")
    RelationshipView set(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID userId,
            @Valid @RequestBody SetRelationship body) {
        return switch (body.type()) {
            case FRIEND -> relationships.requestOrAccept(user.id(), userId);
            case BLOCKED -> relationships.block(user.id(), userId);
        };
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Unfriend, cancel or decline a request, or unblock. Idempotent")
    void remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID userId) {
        relationships.remove(user.id(), userId);
    }
}
