package com.connect.core.community;

import com.connect.core.community.exception.CommunityException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Allocates the per-channel event sequence. Both methods must run inside the caller's transaction:
 * the locks they take are what make the sequence contiguous and the membership check race-free.
 *
 * <p>Lock order is always membership row (FOR SHARE) then channel row (FOR UPDATE). The share lock
 * makes a concurrent removal of the member wait until the write commits, so a revoked member can
 * never append after the revocation committed. The channel row lock serialises writers of one
 * channel; different channels proceed in parallel. This is a deliberate hot-channel bottleneck.
 */
@Service
public class ChannelSequencer {

    private final JdbcClient jdbc;

    public ChannelSequencer(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Locks the actor's membership and the channel; returns the current head. 404 for non-members. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long lockForAppend(UUID actorId, UUID channelId) {
        boolean member = jdbc.sql("""
                        select 1 from channels c
                        join server_members m on m.server_id = c.server_id and m.user_id = :actorId
                        where c.id = :channelId
                        for share of m""")
                .param("actorId", actorId)
                .param("channelId", channelId)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (!member) {
            throw CommunityException.channelNotFound();
        }
        return jdbc.sql("select event_head from channels where id = :channelId for update")
                .param("channelId", channelId)
                .query(Long.class)
                .single();
    }

    /**
     * Advances the head by one and returns the new sequence number. Must follow
     * {@link #lockForAppend}; because it is a transactional counter (not a database SEQUENCE) a
     * rollback also rolls the number back, so committed sequences have no gaps.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(UUID channelId) {
        return jdbc.sql("update channels set event_head = event_head + 1 where id = :channelId returning event_head")
                .param("channelId", channelId)
                .query(Long.class)
                .single();
    }

    /** The committed head, for snapshots taken by readers. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long head(UUID channelId) {
        return jdbc.sql("select event_head from channels where id = :channelId")
                .param("channelId", channelId)
                .query(Long.class)
                .optional()
                .orElseThrow(CommunityException::channelNotFound);
    }
}
