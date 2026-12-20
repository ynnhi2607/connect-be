package com.connect.core.messaging.model;

import java.time.Instant;
import java.util.UUID;

/** A row of the {@code messages} projection. */
public record MessageRow(UUID id, UUID channelId, UUID authorId, long seq, String body, int version,
        Instant createdAt, Instant editedAt, Instant deletedAt) {

    public static MessageRow created(UUID id, UUID channelId, UUID authorId, long seq, String body, Instant now) {
        return new MessageRow(id, channelId, authorId, seq, body, 1, now, null, null);
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public MessageRow edited(String newBody, int newVersion, Instant at) {
        return new MessageRow(id, channelId, authorId, seq, newBody, newVersion, createdAt, at, deletedAt);
    }

    public MessageRow tombstone(int newVersion, Instant at) {
        return new MessageRow(id, channelId, authorId, seq, "", newVersion, createdAt, editedAt, at);
    }
}
