package com.connect.core.community.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Participants of direct message channels and the one-conversation-per-pair index. */
@Repository
public class ParticipantRepository {

    /** A direct message channel in the caller's list. */
    public record DirectRow(UUID channelId, String kind, String name, UUID ownerId, Instant createdAt,
            Instant lastMessageAt) {
    }

    private final JdbcClient jdbc;

    public ParticipantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isParticipant(UUID channelId, UUID userId) {
        return jdbc.sql("select exists(select 1 from channel_participants where channel_id = :c and user_id = :u)")
                .param("c", channelId)
                .param("u", userId)
                .query(Boolean.class)
                .single();
    }

    /** Share-locks the caller's participant row (see ChannelSequencer); empty if not a participant. */
    public boolean lockParticipant(UUID channelId, UUID userId) {
        return jdbc.sql("select 1 from channel_participants where channel_id = :c and user_id = :u for share")
                .param("c", channelId)
                .param("u", userId)
                .query()
                .listOfRows()
                .size() == 1;
    }

    public void insert(UUID channelId, UUID userId, Instant at) {
        jdbc.sql("""
                        insert into channel_participants (channel_id, user_id, joined_at) values (:c, :u, :at)
                        on conflict do nothing""")
                .param("c", channelId)
                .param("u", userId)
                .param("at", Timestamp.from(at))
                .update();
    }

    public boolean delete(UUID channelId, UUID userId) {
        return jdbc.sql("delete from channel_participants where channel_id = :c and user_id = :u")
                .param("c", channelId)
                .param("u", userId)
                .update() > 0;
    }

    /** Participants in join order. */
    public List<UUID> participants(UUID channelId) {
        return jdbc.sql("""
                        select user_id from channel_participants where channel_id = :c
                        order by joined_at, user_id""")
                .param("c", channelId)
                .query(UUID.class)
                .list();
    }

    public Map<UUID, List<UUID>> participants(Collection<UUID> channelIds) {
        if (channelIds.isEmpty()) {
            return Map.of();
        }
        record Pair(UUID channelId, UUID userId) {
        }
        return jdbc.sql("""
                        select channel_id, user_id from channel_participants where channel_id in (:ids)
                        order by joined_at, user_id""")
                .param("ids", channelIds)
                .query((rs, row) -> new Pair(rs.getObject("channel_id", UUID.class), rs.getObject("user_id", UUID.class)))
                .list()
                .stream()
                .collect(Collectors.groupingBy(Pair::channelId,
                        Collectors.mapping(Pair::userId, Collectors.toList())));
    }

    /**
     * The caller's direct messages, most recently active first. Activity comes from the stream-built
     * {@code channel_activity} read model (a read-only join; it may lag the log by a moment).
     */
    public List<DirectRow> directChannelsOf(UUID userId) {
        return jdbc.sql("""
                        select c.id, c.kind, c.name, c.owner_id, c.created_at, a.last_message_at
                        from channel_participants p
                        join channels c on c.id = p.channel_id
                        left join channel_activity a on a.channel_id = c.id
                        where p.user_id = :u and c.kind in ('DM', 'GROUP_DM')
                        order by coalesce(a.last_message_at, c.created_at) desc, c.id""")
                .param("u", userId)
                .query((rs, row) -> new DirectRow(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getString("name"), rs.getObject("owner_id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("last_message_at") == null ? null
                                : rs.getTimestamp("last_message_at").toInstant()))
                .list();
    }

    /** Serialises membership changes of one direct message channel. */
    public void lockChannel(UUID channelId) {
        jdbc.sql("select 1 from channels where id = :c for update").param("c", channelId).query().listOfRows();
    }

    public Optional<UUID> directChannel(UUID low, UUID high) {
        return jdbc.sql("select channel_id from direct_pairs where user_low = :low and user_high = :high")
                .param("low", low)
                .param("high", high)
                .query(UUID.class)
                .optional();
    }

    public void insertDirectPair(UUID low, UUID high, UUID channelId) {
        jdbc.sql("insert into direct_pairs (user_low, user_high, channel_id) values (:low, :high, :c)")
                .param("low", low)
                .param("high", high)
                .param("c", channelId)
                .update();
    }
}
