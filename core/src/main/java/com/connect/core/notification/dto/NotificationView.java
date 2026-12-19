package com.connect.core.notification.dto;

import com.connect.core.identity.dto.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * A mention of the caller.
 *
 * @param excerpt the start of the message, or empty if it was deleted since
 * @param read    marked read, or the caller has read the channel past this message
 */
public record NotificationView(
        UUID id,
        String kind,
        UUID channelId,
        @Schema(types = {"string", "null"}, format = "uuid", description = "Null for direct messages")
        UUID serverId,
        UUID messageId,
        String seq,
        UserSummary actor,
        String excerpt,
        boolean read,
        Instant createdAt) {
}
