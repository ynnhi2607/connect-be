package com.connect.core.messaging.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The per-channel event log: one row per durable change, numbered by the channel sequence. */
@Repository
public class ChannelEventRepository {

    private final JdbcClient jdbc;

    public ChannelEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID channelId, long seq, UUID eventId, String type, UUID actorId, String payloadJson,
            Instant createdAt) {
        jdbc.sql("""
                        insert into channel_events (channel_id, seq, event_id, type, actor_id, payload, created_at)
                        values (:channelId, :seq, :eventId, :type, :actorId, cast(:payload as jsonb), :createdAt)""")
                .param("channelId", channelId)
                .param("seq", seq)
                .param("eventId", eventId)
                .param("type", type)
                .param("actorId", actorId)
                .param("payload", payloadJson)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }
}
