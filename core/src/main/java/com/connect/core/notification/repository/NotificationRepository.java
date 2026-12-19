package com.connect.core.notification.repository;

import com.connect.core.notification.dto.UnreadView;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read states, unread counts derived from the message log, and mention notifications. */
@Repository
public class NotificationRepository {

    public record NotificationRow(UUID id, String kind, UUID channelId, UUID serverId, UUID messageId, long seq,
            UUID actorId, String body, boolean read, Instant createdAt) {
    }

    private final JdbcClient jdbc;

    public NotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Moves the read position forward only (a stale or reordered request never moves it back). */
    public long advance(UUID userId, UUID channelId, long seq, Instant at) {
        return jdbc.sql("""
                        insert into read_states (user_id, channel_id, last_read_seq, updated_at)
                        values (:userId, :channelId, :seq, :at)
                        on conflict (user_id, channel_id) do update set
                            last_read_seq = greatest(read_states.last_read_seq, excluded.last_read_seq),
                            updated_at = excluded.updated_at
                        returning last_read_seq""")
                .param("userId", userId)
                .param("channelId", channelId)
                .param("seq", seq)
                .param("at", Timestamp.from(at))
                .query(Long.class)
                .single();
    }

    public void markMentionsRead(UUID userId, UUID channelId, long throughSeq, Instant at) {
        jdbc.sql("""
                        update notifications set read_at = :at
                        where user_id = :userId and channel_id = :channelId and seq <= :seq and read_at is null""")
                .param("userId", userId)
                .param("channelId", channelId)
                .param("seq", throughSeq)
                .param("at", Timestamp.from(at))
                .update();
    }

    /**
     * Channels with unread messages or mentions. Without a stored read state, only messages after the
     * user joined count (joining a server does not flood them with its history). Counts stop at
     * {@link UnreadView#CAP}.
     */
    public List<UnreadView> unread(UUID userId) {
        return jdbc.sql("""
                        with accessible as (
                            select c.id as channel_id, c.server_id, m.joined_at as since
                            from server_members m join channels c on c.server_id = m.server_id
                            where m.user_id = :me
                            union all
                            select p.channel_id, null, p.joined_at
                            from channel_participants p where p.user_id = :me
                        ), counted as (
                            select a.channel_id, a.server_id, coalesce(r.last_read_seq, 0) as last_read,
                                   (select count(*) from (
                                        select 1 from messages msg
                                        where msg.channel_id = a.channel_id
                                          and msg.created_seq > coalesce(r.last_read_seq, 0)
                                          and msg.author_id <> :me and msg.deleted_at is null
                                          and (r.last_read_seq is not null or msg.created_at > a.since)
                                        limit :cap) capped) as unread,
                                   (select count(*) from notifications n
                                    where n.user_id = :me and n.channel_id = a.channel_id and n.read_at is null
                                      and n.seq > coalesce(r.last_read_seq, 0)) as mentions
                            from accessible a
                            left join read_states r on r.user_id = :me and r.channel_id = a.channel_id
                        )
                        select * from counted where unread > 0 or mentions > 0""")
                .param("me", userId)
                .param("cap", UnreadView.CAP)
                .query((rs, row) -> new UnreadView(rs.getObject("channel_id", UUID.class),
                        rs.getObject("server_id", UUID.class), Long.toString(rs.getLong("last_read")),
                        rs.getInt("unread"), rs.getInt("mentions")))
                .list();
    }

    /** @return true if inserted (false when this event already notified this user) */
    public boolean insertMention(UUID id, UUID userId, UUID eventId, UUID channelId, UUID messageId, long seq,
            UUID actorId, Instant at) {
        return jdbc.sql("""
                        insert into notifications
                            (id, user_id, event_id, kind, channel_id, message_id, seq, actor_id, created_at)
                        values (:id, :userId, :eventId, 'MENTION', :channelId, :messageId, :seq, :actorId, :at)
                        on conflict (user_id, event_id, kind) do nothing""")
                .param("id", id)
                .param("userId", userId)
                .param("eventId", eventId)
                .param("channelId", channelId)
                .param("messageId", messageId)
                .param("seq", seq)
                .param("actorId", actorId)
                .param("at", Timestamp.from(at))
                .update() == 1;
    }

    /** Newest first, keyset on the time-ordered id. */
    public List<NotificationRow> page(UUID userId, UUID before, int limit) {
        return jdbc.sql("""
                        select n.id, n.kind, n.channel_id, c.server_id, n.message_id, n.seq, n.actor_id,
                               case when m.deleted_at is null then m.body else '' end as body,
                               (n.read_at is not null or n.seq <= coalesce(r.last_read_seq, 0)) as read,
                               n.created_at
                        from notifications n
                        join channels c on c.id = n.channel_id
                        left join messages m on m.id = n.message_id
                        left join read_states r on r.user_id = n.user_id and r.channel_id = n.channel_id
                        where n.user_id = :userId and (cast(:before as uuid) is null or n.id < :before)
                        order by n.id desc
                        limit :limit""")
                .param("userId", userId)
                .param("before", before)
                .param("limit", limit)
                .query((rs, row) -> new NotificationRow(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getObject("channel_id", UUID.class), rs.getObject("server_id", UUID.class),
                        rs.getObject("message_id", UUID.class), rs.getLong("seq"), rs.getObject("actor_id", UUID.class),
                        rs.getString("body"), rs.getBoolean("read"), rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public int unreadCount(UUID userId) {
        return jdbc.sql("""
                        select count(*) from notifications n
                        left join read_states r on r.user_id = n.user_id and r.channel_id = n.channel_id
                        where n.user_id = :userId and n.read_at is null and n.seq > coalesce(r.last_read_seq, 0)""")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    public void markAllRead(UUID userId, Instant at) {
        jdbc.sql("update notifications set read_at = :at where user_id = :userId and read_at is null")
                .param("userId", userId)
                .param("at", Timestamp.from(at))
                .update();
    }

    /** Same table and semantics as the activity consumer's inbox, namespaced by consumer. */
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
}
