package com.connect.core.messaging.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A message as clients see it. {@code seq} is the channel sequence at creation as a decimal string,
 * because JavaScript numbers lose precision above 2^53. {@code version} increases with every edit and
 * the deletion; clients send it back in {@code If-Match} to edit.
 *
 * @param deleted   tombstone: the body is empty and the message can no longer change
 * @param reactions per emoji: how many users reacted and whether the viewer did
 */
public record MessageView(
        UUID id,
        UUID channelId,
        String seq,
        UUID authorId,
        String authorName,
        String body,
        int version,
        Instant createdAt,
        @Schema(types = {"string", "null"}, format = "date-time", description = "Last edit, or null")
        Instant editedAt,
        boolean deleted,
        List<ReactionSummary> reactions,
        @Schema(allowableValues = {"TEXT", "CALL"}, description = "CALL: a call summary posted by the server")
        String kind,
        @Schema(types = {"object", "null"}, description = "Set for CALL messages")
        CallSummary call) {

    public MessageView {
        // Results stored before message kinds existed are replayed without these fields.
        kind = kind == null ? "TEXT" : kind;
        // Results stored before reactions existed are replayed without the field.
        reactions = reactions == null ? List.of() : List.copyOf(reactions);
    }
}
