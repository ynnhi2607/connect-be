package com.connect.core.messaging.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The transactional outbox: written with each channel event, drained by the relay. */
@Repository
public class OutboxRepository {

    /** PostgreSQL notification channel the relay listens on; delivered only when the writer commits. */
    public static final String NOTIFY_CHANNEL = "outbox_pending";

    /** A pending row joined with its event. */
    public record PendingRow(long id, ChannelEventRepository.StoredEvent event) {
    }

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Must run in the transaction that appends the event, while the channel row is locked. */
    public void insert(UUID eventId, UUID channelId, long seq) {
        jdbc.sql("insert into outbox (event_id, channel_id, seq) values (:eventId, :channelId, :seq)")
                .param("eventId", eventId)
                .param("channelId", channelId)
                .param("seq", seq)
                .update();
        // Wakes the relay on commit (rolled-back transactions notify nobody; repeats are coalesced).
        jdbc.sql("notify " + NOTIFY_CHANNEL).update();
    }

    public List<PendingRow> pending(int limit) {
        return jdbc.sql("""
                        select o.id, e.event_id, e.channel_id, e.seq, e.type, e.actor_id, e.created_at,
                               e.payload::text as payload
                        from outbox o
                        join channel_events e on e.event_id = o.event_id
                        where o.published_at is null
                        order by o.id
                        limit :limit""")
                .param("limit", limit)
                .query((rs, row) -> new PendingRow(rs.getLong("id"), new ChannelEventRepository.StoredEvent(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("channel_id", UUID.class),
                        rs.getLong("seq"),
                        rs.getString("type"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("payload"))))
                .list();
    }

    public void markPublished(Collection<Long> ids, Instant at) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("update outbox set published_at = :at where id in (:ids) and published_at is null")
                .param("at", Timestamp.from(at))
                .param("ids", ids)
                .update();
    }

    public void recordFailure(long id, String error, Instant nextAttemptAt) {
        jdbc.sql("""
                        update outbox
                        set attempts = attempts + 1, last_error = left(:error, 2000), next_attempt_at = :next
                        where id = :id""")
                .param("id", id)
                .param("error", error)
                .param("next", Timestamp.from(nextAttemptAt))
                .update();
    }

    public long pendingCount() {
        return jdbc.sql("select count(*) from outbox where published_at is null").query(Long.class).single();
    }

    public int deletePublishedBefore(Instant cutoff) {
        return jdbc.sql("delete from outbox where published_at < :cutoff")
                .param("cutoff", Timestamp.from(cutoff))
                .update();
    }
}
