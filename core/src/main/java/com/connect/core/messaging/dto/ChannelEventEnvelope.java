package com.connect.core.messaging.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A durable channel event as delivered to clients, both live over the WebSocket and through catch-up.
 * Clients apply events in {@code seq} order, ignore {@code seq <= cursor} (duplicates) and fetch missing
 * ranges instead of skipping them. An unknown {@code schemaVersion} must not be silently ignored.
 *
 * @param type message.created | message.updated | message.deleted | reaction.added | reaction.removed
 */
public record ChannelEventEnvelope(
        int schemaVersion,
        UUID eventId,
        UUID channelId,
        String seq,
        String type,
        UUID actorId,
        Instant occurredAt,
        @Schema(description = "Type-specific canonical state delta") Map<String, Object> payload) {

    public static final int SCHEMA_VERSION = 1;
}
