package com.connect.core.messaging.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * A message as clients see it. {@code seq} is the channel sequence as a decimal string, because
 * JavaScript numbers lose precision above 2^53.
 */
public record MessageView(
        UUID id,
        UUID channelId,
        String seq,
        UUID authorId,
        String authorName,
        String body,
        int version,
        Instant createdAt) {
}
