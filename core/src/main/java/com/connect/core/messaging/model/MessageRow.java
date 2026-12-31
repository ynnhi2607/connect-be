package com.connect.core.messaging.model;

import com.connect.core.messaging.dto.CallSummary;
import java.time.Instant;
import java.util.UUID;

/** A row of the {@code messages} projection; {@code call} is set only for CALL messages. */
public record MessageRow(UUID id, UUID channelId, UUID authorId, long seq, String body, int version,
        Instant createdAt, Instant editedAt, Instant deletedAt, CallSummary call) {

    public static MessageRow created(UUID id, UUID channelId, UUID authorId, long seq, String body, Instant now) {
        return new MessageRow(id, channelId, authorId, seq, body, 1, now, null, null, null);
    }

    public static MessageRow call(UUID id, UUID channelId, UUID callerId, long seq, CallSummary call, Instant now) {
        return new MessageRow(id, channelId, callerId, seq, call.describe(), 1, now, null, null, call);
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public boolean isCall() {
        return call != null;
    }

    public MessageRow edited(String newBody, int newVersion, Instant at) {
        return new MessageRow(id, channelId, authorId, seq, newBody, newVersion, createdAt, at, deletedAt, call);
    }

    public MessageRow tombstone(int newVersion, Instant at) {
        return new MessageRow(id, channelId, authorId, seq, "", newVersion, createdAt, editedAt, at, call);
    }
}
