package com.connect.core.messaging.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The per-channel event log: one row per durable change, numbered by the channel sequence. */
@Repository
public class ChannelEventRepository {

    /** A stored event with its payload as raw JSON. */
    public record StoredEvent(UUID eventId, UUID channelId, long seq, String type, UUID actorId, Instant createdAt,
            String payloadJson) {
    }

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

    /** Events with {@code after < seq <= through}, ascending; served by the (channel_id, seq) primary key. */
    public List<StoredEvent> findRange(UUID channelId, long after, long through, int limit) {
        return jdbc.sql("""
                        select event_id, channel_id, seq, type, actor_id, created_at, payload::text as payload
                        from channel_events
                        where channel_id = :channelId and seq > :after and seq <= :through
                        order by seq
                        limit :limit""")
                .param("channelId", channelId)
                .param("after", after)
                .param("through", through)
                .param("limit", limit)
                .query((rs, row) -> new StoredEvent(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("channel_id", UUID.class),
                        rs.getLong("seq"),
                        rs.getString("type"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("payload")))
                .list();
    }
}
