package com.connect.core.activity.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ActivityRepository {

    private final JdbcClient jdbc;

    public ActivityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this is the first time {@code consumer} sees the event */
    public boolean recordInInbox(String consumer, UUID eventId, Instant at) {
        return jdbc.sql("""
                        insert into consumer_inbox (consumer_name, event_id, processed_at)
                        values (:consumer, :eventId, :at)
                        on conflict do nothing""")
                .param("consumer", consumer)
                .param("eventId", eventId)
                .param("at", Timestamp.from(at))
                .update() == 1;
    }

    /** Applies a delta; skipped silently when the channel no longer exists (deleted after the event). */
    public void add(UUID channelId, long messageDelta, Instant messageAt, long seq) {
        jdbc.sql("""
                        insert into channel_activity (channel_id, message_count, last_message_at, last_seq)
                        select c.id, greatest(cast(:delta as bigint), 0), cast(:at as timestamptz),
                               cast(:seq as bigint)
                        from channels c
                        where c.id = :channelId
                        on conflict (channel_id) do update set
                            message_count = greatest(channel_activity.message_count + cast(:delta as bigint), 0),
                            last_message_at = greatest(channel_activity.last_message_at, excluded.last_message_at),
                            last_seq = greatest(channel_activity.last_seq, excluded.last_seq)""")
                .param("channelId", channelId)
                .param("delta", messageDelta)
                .param("at", messageAt == null ? null : messageAt.atOffset(ZoneOffset.UTC))
                .param("seq", seq)
                .update();
    }

    public long messageCount(UUID channelId) {
        return jdbc.sql("select message_count from channel_activity where channel_id = :channelId")
                .param("channelId", channelId)
                .query(Long.class)
                .optional()
                .orElse(0L);
    }
}
