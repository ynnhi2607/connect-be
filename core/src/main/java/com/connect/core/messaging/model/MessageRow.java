package com.connect.core.messaging.model;

import java.time.Instant;
import java.util.UUID;

/** A row of the {@code messages} projection. */
public record MessageRow(UUID id, UUID channelId, UUID authorId, long seq, String body, int version,
        Instant createdAt) {
}
