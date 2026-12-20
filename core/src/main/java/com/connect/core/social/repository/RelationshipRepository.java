package com.connect.core.social.repository;

import com.connect.core.shared.lock.PairLocks;
import com.connect.core.social.dto.RelationshipView.RelationshipType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RelationshipRepository {

    /** One relationship row as seen from the caller. */
    public record Row(UUID userId, RelationshipType type, Instant since) {
    }

    private final JdbcClient jdbc;

    public RelationshipRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Everything the caller sees: friends, requests both ways and their own blocks. */
    public List<Row> forUser(UUID userId) {
        return jdbc.sql("""
                        select case when user_low = :me then user_high else user_low end as other,
                               'FRIEND' as type, created_at
                        from friendships where user_low = :me or user_high = :me
                        union all
                        select sender_id, 'INCOMING', created_at from friend_requests where recipient_id = :me
                        union all
                        select recipient_id, 'OUTGOING', created_at from friend_requests where sender_id = :me
                        union all
                        select blocked_id, 'BLOCKED', created_at from blocks where blocker_id = :me
                        order by 3 desc""")
                .param("me", userId)
                .query((rs, row) -> new Row(rs.getObject("other", UUID.class),
                        RelationshipType.valueOf(rs.getString("type")), rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public boolean areFriends(UUID a, UUID b) {
        return jdbc.sql("select exists(select 1 from friendships where user_low = :low and user_high = :high)")
                .param("low", PairLocks.low(a, b))
                .param("high", PairLocks.high(a, b))
                .query(Boolean.class)
                .single();
    }

    public void insertFriendship(UUID a, UUID b, Instant at) {
        jdbc.sql("""
                        insert into friendships (user_low, user_high, created_at) values (:low, :high, :at)
                        on conflict do nothing""")
                .param("low", PairLocks.low(a, b))
                .param("high", PairLocks.high(a, b))
                .param("at", Timestamp.from(at))
                .update();
    }

    public boolean deleteFriendship(UUID a, UUID b) {
        return jdbc.sql("delete from friendships where user_low = :low and user_high = :high")
                .param("low", PairLocks.low(a, b))
                .param("high", PairLocks.high(a, b))
                .update() > 0;
    }

    public boolean requestExists(UUID sender, UUID recipient) {
        return jdbc.sql("select exists(select 1 from friend_requests where sender_id = :s and recipient_id = :r)")
                .param("s", sender)
                .param("r", recipient)
                .query(Boolean.class)
                .single();
    }

    public void insertRequest(UUID sender, UUID recipient, Instant at) {
        jdbc.sql("""
                        insert into friend_requests (sender_id, recipient_id, created_at) values (:s, :r, :at)
                        on conflict do nothing""")
                .param("s", sender)
                .param("r", recipient)
                .param("at", Timestamp.from(at))
                .update();
    }

    public void deleteRequest(UUID sender, UUID recipient) {
        jdbc.sql("delete from friend_requests where sender_id = :s and recipient_id = :r")
                .param("s", sender)
                .param("r", recipient)
                .update();
    }

    public boolean blocks(UUID blocker, UUID blocked) {
        return jdbc.sql("select exists(select 1 from blocks where blocker_id = :a and blocked_id = :b)")
                .param("a", blocker)
                .param("b", blocked)
                .query(Boolean.class)
                .single();
    }

    public boolean blockedEitherWay(UUID a, UUID b) {
        return jdbc.sql("""
                        select exists(select 1 from blocks
                                      where (blocker_id = :a and blocked_id = :b)
                                         or (blocker_id = :b and blocked_id = :a))""")
                .param("a", a)
                .param("b", b)
                .query(Boolean.class)
                .single();
    }

    public void insertBlock(UUID blocker, UUID blocked, Instant at) {
        jdbc.sql("""
                        insert into blocks (blocker_id, blocked_id, created_at) values (:a, :b, :at)
                        on conflict do nothing""")
                .param("a", blocker)
                .param("b", blocked)
                .param("at", Timestamp.from(at))
                .update();
    }

    public void deleteBlock(UUID blocker, UUID blocked) {
        jdbc.sql("delete from blocks where blocker_id = :a and blocked_id = :b")
                .param("a", blocker)
                .param("b", blocked)
                .update();
    }
}
