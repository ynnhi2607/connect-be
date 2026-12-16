package com.connect.api.messaging;

import com.connect.api.security.CurrentUser;
import com.connect.core.messaging.MessageService;
import com.connect.core.messaging.dto.MessagePage;
import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.SendResult;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    private final MessageService messages;

    MessageController(MessageService messages) {
        this.messages = messages;
    }

    /** Body length is enforced in characters by the service; this only bounds the payload size. */
    record SendMessage(@NotNull @Size(max = 4 * MessageService.MAX_LENGTH) String body) {
    }

    @PostMapping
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
            @Valid @RequestBody SendMessage body) {
        SendResult result = messages.send(user.id(), channelId, idempotencyKey, body.body());
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header(REPLAYED_HEADER, Boolean.toString(result.replayed()))
                .body(result.message());
    }

    @GetMapping
    @Operation(summary = "History, oldest first, using keyset pagination by sequence",
            description = "Omit `before` for the latest page; pass `nextBefore` from a page to get older messages.")
    MessagePage history(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @RequestParam(required = false) @Min(1) Long before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return messages.history(user.id(), channelId, before, limit);
    }
}
