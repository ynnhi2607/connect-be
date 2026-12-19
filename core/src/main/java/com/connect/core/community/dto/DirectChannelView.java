package com.connect.core.community.dto;

import com.connect.core.community.ChannelKind;
import com.connect.core.identity.dto.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A direct message conversation. Messages use the ordinary channel endpoints and realtime protocol with
 * {@code id} as the channel id.
 *
 * @param participants everyone in the conversation, including the caller, in join order
 */
public record DirectChannelView(
        UUID id,
        ChannelKind kind,
        @Schema(types = {"string", "null"}, description = "Group name, or null (clients then list the people)")
        String name,
        @Schema(types = {"string", "null"}, format = "uuid", description = "Group owner; null for 1:1")
        UUID ownerId,
        List<UserSummary> participants,
        @Schema(types = {"string", "null"}, format = "date-time", description = "Last message, or null")
        Instant lastMessageAt,
        Instant createdAt) {
}
