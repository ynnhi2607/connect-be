package com.connect.core.community;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only membership questions for other modules (stream consumers, the realtime gateway). Unlike the
 * request-facing services these answer with booleans and sets instead of throwing, so they can run
 * inside a caller's transaction without marking it rollback-only.
 */
@Service
public class CommunityDirectory {

    private final JdbcClient jdbc;

    public CommunityDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the user may read the channel (server member or direct message participant). */
    @Transactional(readOnly = true)
    public boolean canRead(UUID userId, UUID channelId) {
        return jdbc.sql("""
                        select exists(
                            select 1 from channels c
                            where c.id = :channelId
                              and (exists(select 1 from server_members m
                                          where m.server_id = c.server_id and m.user_id = :userId)
                                   or exists(select 1 from channel_participants p
                                             where p.channel_id = c.id and p.user_id = :userId)))""")
                .param("userId", userId)
                .param("channelId", channelId)
                .query(Boolean.class)
                .single();
    }

    /** A (user, channel) pair, e.g. one live subscription. */
    public record Access(UUID userId, UUID channelId) {
    }

    /**
     * The subset of {@code pairs} that are still allowed (one query per call). Used to audit live
     * subscriptions against the authoritative membership.
     */
    @Transactional(readOnly = true)
    public Set<Access> stillReadable(Collection<Access> pairs) {
        if (pairs.isEmpty()) {
            return Set.of();
        }
        UUID[] users = pairs.stream().map(Access::userId).toArray(UUID[]::new);
        UUID[] channels = pairs.stream().map(Access::channelId).toArray(UUID[]::new);
        return new HashSet<>(jdbc.sql("""
                        select p.user_id, p.channel_id
                        from unnest(cast(:users as uuid[]), cast(:channels as uuid[])) as p(user_id, channel_id)
                        join channels c on c.id = p.channel_id
                        where exists(select 1 from server_members m
                                     where m.server_id = c.server_id and m.user_id = p.user_id)
                           or exists(select 1 from channel_participants cp
                                     where cp.channel_id = c.id and cp.user_id = p.user_id)""")
                .param("users", users)
                .param("channels", channels)
                .query((rs, row) -> new Access(rs.getObject("user_id", UUID.class), rs.getObject("channel_id", UUID.class)))
                .list());
    }

    /** The server of a channel; empty for direct messages and unknown channels. */
    @Transactional(readOnly = true)
    public Optional<UUID> serverOf(UUID channelId) {
        return jdbc.sql("select server_id from channels where id = :channelId and server_id is not null")
                .param("channelId", channelId)
                .query(UUID.class)
                .optional();
    }

    /** The subset of {@code serverIds} the user belongs to. */
    @Transactional(readOnly = true)
    public Set<UUID> memberServers(UUID userId, Collection<UUID> serverIds) {
        if (serverIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                        select server_id from server_members where user_id = :userId and server_id in (:ids)""")
                .param("userId", userId)
                .param("ids", serverIds)
                .query(UUID.class)
                .list());
    }

    /**
     * The subset of {@code candidates} whose presence the user may see: friends, people sharing a
     * server and people sharing a direct message. Never strangers.
     */
    @Transactional(readOnly = true)
    public Set<UUID> visiblePeople(UUID userId, Collection<UUID> candidates) {
        if (candidates.isEmpty()) {
            return Set.of();
        }
        List<UUID> visible = jdbc.sql("""
                        select u.id from users u
                        where u.id in (:ids) and (
                            exists(select 1 from friendships f
                                   where (f.user_low = :me and f.user_high = u.id)
                                      or (f.user_high = :me and f.user_low = u.id))
                            or exists(select 1 from server_members a
                                      join server_members b on b.server_id = a.server_id
                                      where a.user_id = :me and b.user_id = u.id)
                            or exists(select 1 from channel_participants a
                                      join channel_participants b on b.channel_id = a.channel_id
                                      where a.user_id = :me and b.user_id = u.id))""")
                .param("me", userId)
                .param("ids", candidates)
                .query(UUID.class)
                .list();
        return new HashSet<>(visible);
    }
}
