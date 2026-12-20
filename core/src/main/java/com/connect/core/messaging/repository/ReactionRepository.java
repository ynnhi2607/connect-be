package com.connect.core.messaging.repository;

import com.connect.core.messaging.dto.ReactionSummary;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ReactionRepository {

    private final JdbcClient jdbc;

    public ReactionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if the reaction was added, false if the user already had it */
    public boolean addIfAbsent(UUID messageId, UUID userId, String emoji, Instant now) {
        return jdbc.sql("""
                        insert into reactions (message_id, user_id, emoji, created_at)
                        values (:messageId, :userId, :emoji, :now)
                        on conflict (message_id, user_id, emoji) do nothing""")
                .param("messageId", messageId)
                .param("userId", userId)
                .param("emoji", emoji)
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    /** @return true if a reaction was removed, false if the user did not have it */
    public boolean remove(UUID messageId, UUID userId, String emoji) {
        return jdbc.sql("delete from reactions where message_id = :messageId and user_id = :userId and emoji = :emoji")
                .param("messageId", messageId)
                .param("userId", userId)
                .param("emoji", emoji)
                .update() == 1;
    }

    public void removeAll(UUID messageId) {
        jdbc.sql("delete from reactions where message_id = :messageId").param("messageId", messageId).update();
    }

    public boolean exists(UUID messageId, String emoji) {
        return jdbc.sql("select exists (select 1 from reactions where message_id = :messageId and emoji = :emoji)")
                .param("messageId", messageId)
                .param("emoji", emoji)
                .query(Boolean.class)
                .single();
    }

    public long count(UUID messageId, String emoji) {
        return jdbc.sql("select count(*) from reactions where message_id = :messageId and emoji = :emoji")
                .param("messageId", messageId)
                .param("emoji", emoji)
                .query(Long.class)
                .single();
    }

    public int distinctEmojiCount(UUID messageId) {
        return jdbc.sql("select count(distinct emoji) from reactions where message_id = :messageId")
                .param("messageId", messageId)
                .query(Integer.class)
                .single();
    }

    /** Per message: each emoji with its count and whether {@code viewerId} reacted, in first-use order. */
    public Map<UUID, List<ReactionSummary>> summaries(Collection<UUID> messageIds, UUID viewerId) {
        Map<UUID, List<ReactionSummary>> result = new HashMap<>();
        if (messageIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                        select message_id, emoji, count(*) as total, bool_or(user_id = :viewerId) as me
                        from reactions
                        where message_id in (:messageIds)
                        group by message_id, emoji
                        order by message_id, min(created_at), emoji""")
                .param("viewerId", viewerId)
                .param("messageIds", messageIds)
                .query((rs, row) -> {
                    result.computeIfAbsent(rs.getObject("message_id", UUID.class), id -> new ArrayList<>())
                            .add(new ReactionSummary(rs.getString("emoji"), rs.getLong("total"), rs.getBoolean("me")));
                    return null;
                })
                .list();
        return result;
    }
}
