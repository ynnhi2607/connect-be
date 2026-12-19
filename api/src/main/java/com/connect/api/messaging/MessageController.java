package com.connect.api.messaging;

import com.connect.api.security.CurrentUser;
import com.connect.core.messaging.MessageMutationService;
import com.connect.core.messaging.MessageService;
import com.connect.core.messaging.dto.MessagePage;
import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.SendResult;
import com.connect.core.messaging.exception.MessagingException;
import com.connect.api.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/channels/{channelId}/messages")
@Tag(name = "Messages")
class MessageController {

    /** Header set on a replayed response (IETF Idempotency-Key draft convention). */
    static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final Pattern IF_MATCH = Pattern.compile("^(?:W/)?\"?(\\d{1,9})\"?$");

    private final MessageService messages;
    private final MessageMutationService mutations;

    MessageController(MessageService messages, MessageMutationService mutations) {
        this.messages = messages;
        this.mutations = mutations;
    }

    /** Body length is enforced in characters by the service; this only bounds the payload size. */
    record MessageBody(@NotNull @Size(max = 4 * MessageService.MAX_LENGTH) String body) {
    }

    @PostMapping
    @RateLimited(value = "message-send", skipReplays = true)
    @RateLimited(value = "channel-send", scope = RateLimited.Scope.CHANNEL, skipReplays = true)
    @Operation(summary = "Send a message idempotently",
            description = """
                    Retry with the same Idempotency-Key after a timeout: the original result is returned \
                    (200 with Idempotent-Replayed: true) and nothing is posted twice. Reusing a key for a \
                    different message returns 409.""")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "200", description = "Replay of an earlier request with the same key")
    ResponseEntity<MessageView> send(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @Parameter(description = "Client-generated UUID, stable across retries of one message")
            @RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Valid @RequestBody MessageBody body) {
        SendResult result = messages.send(user.id(), channelId, idempotencyKey, body.body());
        return respond(result, result.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
    }

    @GetMapping
    @Operation(summary = "History, oldest first, using keyset pagination by sequence",
            description = "Omit `before` for the latest page; pass `nextBefore` from a page to get older messages.")
    MessagePage history(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @RequestParam(required = false) @Min(1) Long before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return messages.history(user.id(), channelId, before, limit);
    }

    @PatchMapping("/{messageId}")
    @RateLimited(value = "message-mutation", skipReplays = true)
    @Operation(summary = "Edit your message",
            description = """
                    If-Match must carry the version being edited (e.g. "3"). If the message changed in the \
                    meantime the edit is rejected with 409 version_conflict; without If-Match: 428.""")
    ResponseEntity<MessageView> edit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @PathVariable UUID messageId,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Parameter(description = "Version being edited, as returned in `version` or the ETag header")
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody MessageBody body) {
        int expectedVersion = parseIfMatch(ifMatch);
        return respond(mutations.edit(user.id(), channelId, messageId, idempotencyKey, expectedVersion, body.body()),
                HttpStatus.OK);
    }

    @DeleteMapping("/{messageId}")
    @RateLimited(value = "message-mutation", skipReplays = true)
    @Operation(summary = "Delete a message (author or moderator); deleting again is a no-op")
    ResponseEntity<MessageView> delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @PathVariable UUID messageId, @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
        return respond(mutations.delete(user.id(), channelId, messageId, idempotencyKey), HttpStatus.OK);
    }

    @PutMapping("/{messageId}/reactions/{emoji}")
    @RateLimited(value = "message-mutation", skipReplays = true)
    @Operation(summary = "Add your reaction (desired state: adding twice is a no-op)")
    ResponseEntity<MessageView> addReaction(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @PathVariable UUID messageId, @PathVariable String emoji,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
        return respond(mutations.react(user.id(), channelId, messageId, idempotencyKey, emoji, true), HttpStatus.OK);
    }

    @DeleteMapping("/{messageId}/reactions/{emoji}")
    @RateLimited(value = "message-mutation", skipReplays = true)
    @Operation(summary = "Remove your reaction (removing an absent reaction is a no-op)")
    ResponseEntity<MessageView> removeReaction(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID channelId, @PathVariable UUID messageId, @PathVariable String emoji,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
        return respond(mutations.react(user.id(), channelId, messageId, idempotencyKey, emoji, false), HttpStatus.OK);
    }

    private static ResponseEntity<MessageView> respond(SendResult result, HttpStatus status) {
        return ResponseEntity.status(status)
                .header(REPLAYED_HEADER, Boolean.toString(result.replayed()))
                .eTag("\"" + result.message().version() + "\"")
                .body(result.message());
    }

    private static int parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw MessagingException.ifMatchRequired();
        }
        Matcher matcher = IF_MATCH.matcher(ifMatch.strip());
        if (!matcher.matches()) {
            throw MessagingException.invalidIfMatch();
        }
        return Integer.parseInt(matcher.group(1));
    }
}
