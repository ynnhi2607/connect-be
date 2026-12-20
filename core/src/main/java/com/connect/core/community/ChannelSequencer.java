package com.connect.core.community;

import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.repository.ParticipantRepository;
import com.connect.core.social.RelationshipService;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Allocates the per-channel event sequence. Both methods must run inside the caller's transaction:
 * the locks they take are what make the sequence contiguous and the membership check race-free.
 *
 * <p>Lock order is always membership or participant row (FOR SHARE) then channel row (FOR UPDATE). The share lock
 * makes a concurrent removal of the member wait until the write commits, so a revoked member can
 * never append after the revocation committed. The channel row lock serialises writers of one
 * channel; different channels proceed in parallel. This is a deliberate hot-channel bottleneck.
 */
@Service
public class ChannelSequencer {

    private final JdbcClient jdbc;
    private final ParticipantRepository participants;
    private final RelationshipService relationships;

    public ChannelSequencer(JdbcClient jdbc, ParticipantRepository participants, RelationshipService relationships) {
        this.jdbc = jdbc;
        this.participants = participants;
        this.relationships = relationships;
    }

    /** What a writer learns while holding the locks: the head and its role, read under the share lock. */
    public record AppendLock(long head, ServerRole role) {
    }

    /**
     * Locks the actor's membership (server channels) or participant row (direct messages), then the
     * channel. 404 for outsiders. In a 1:1 direct message a block in either direction forbids writing
     * (403 {@code dm_blocked}); reading stays possible. Participants of direct messages never moderate.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AppendLock lockForAppend(UUID actorId, UUID channelId) {
        record Target(UUID serverId, ChannelKind kind) {
        }
        Target target = jdbc.sql("select server_id, kind from channels where id = :channelId")
                .param("channelId", channelId)
                .query((rs, row) -> new Target(rs.getObject("server_id", UUID.class),
                        ChannelKind.valueOf(rs.getString("kind"))))
                .optional()
                .orElseThrow(CommunityException::channelNotFound);
        ServerRole role = target.serverId() == null
                ? lockParticipant(actorId, channelId, target.kind())
                : lockMember(actorId, channelId);
        if (target.kind() == ChannelKind.VOICE) {
            // Checked after the membership lock, so outsiders still get "not found".
            throw CommunityException.notATextChannel();
        }
        long head = jdbc.sql("select event_head from channels where id = :channelId for update")
                .param("channelId", channelId)
                .query(Long.class)
                .single();
        return new AppendLock(head, role);
    }

    private ServerRole lockMember(UUID actorId, UUID channelId) {
        return jdbc.sql("""
                        select m.role from channels c
                        join server_members m on m.server_id = c.server_id and m.user_id = :actorId
                        where c.id = :channelId
                        for share of m""")
                .param("actorId", actorId)
                .param("channelId", channelId)
                .query((rs, row) -> ServerRole.valueOf(rs.getString("role")))
                .optional()
                .orElseThrow(CommunityException::channelNotFound);
    }

    private ServerRole lockParticipant(UUID actorId, UUID channelId, ChannelKind kind) {
        if (!participants.lockParticipant(channelId, actorId)) {
            throw CommunityException.channelNotFound();
        }
        if (kind == ChannelKind.DM) {
            participants.participants(channelId).stream()
                    .filter(other -> !other.equals(actorId))
                    .filter(other -> relationships.blockedEitherWay(actorId, other))
                    .findAny()
                    .ifPresent(blocked -> {
                        throw CommunityException.directMessageBlocked();
                    });
        }
        return ServerRole.MEMBER;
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
