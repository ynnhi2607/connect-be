package com.connect.core.social;

import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.shared.event.UserNotice;
import com.connect.core.shared.lock.PairLocks;
import com.connect.core.social.dto.RelationshipView;
import com.connect.core.social.dto.RelationshipView.RelationshipType;
import com.connect.core.social.exception.SocialException;
import com.connect.core.social.repository.RelationshipRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Friends, friend requests and blocks. Every change to a pair of users runs under that pair's advisory
 * lock ({@link PairLocks}), so crossing requests, accept-versus-cancel and block-versus-request races
 * resolve to one consistent state:
 *
 * <ul>
 *   <li>A request to someone who already asked you accepts theirs (no two pending requests in a pair).
 *   <li>Blocking removes the friendship and requests both ways; a blocked user cannot send requests
 *       (and gets the same answer as any refused request, so the block stays private).
 *   <li>{@link #remove} undoes whatever the caller has with the other user: unfriend, cancel, decline or
 *       unblock. It never removes a block the other user placed.
 * </ul>
 */
@Service
public class RelationshipService {

    private static final String PAIR = "relationship";

    private final RelationshipRepository relationships;
    private final AccountService accounts;
    private final PairLocks locks;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public RelationshipService(RelationshipRepository relationships, AccountService accounts, PairLocks locks,
            ApplicationEventPublisher events, Clock clock) {
        this.relationships = relationships;
        this.accounts = accounts;
        this.locks = locks;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RelationshipView> list(UUID actorId) {
        List<RelationshipRepository.Row> rows = relationships.forUser(actorId);
        Map<UUID, UserSummary> users = accounts.summaries(rows.stream().map(RelationshipRepository.Row::userId).toList());
        return rows.stream()
                .filter(row -> users.containsKey(row.userId()))
                .map(row -> new RelationshipView(users.get(row.userId()), row.type(), row.since()))
                .toList();
    }

    /** Sends a friend request to {@code username} (or accepts theirs). */
    @Transactional
    public RelationshipView requestByUsername(UUID actorId, String username) {
        UserSummary target = accounts.findByUsername(username).orElseThrow(SocialException::userNotFound);
        return requestOrAccept(actorId, target.id());
    }

    /**
     * Sends a friend request, or accepts the target's pending request. Idempotent: repeating it returns
     * the current state (OUTGOING while pending, FRIEND once accepted).
     */
    @Transactional
    public RelationshipView requestOrAccept(UUID actorId, UUID targetId) {
        UserSummary target = requireOther(actorId, targetId);
        locks.lock(PAIR, actorId, targetId);
        Instant now = clock.instant();
        if (relationships.blocks(actorId, targetId)) {
            throw SocialException.youBlockedThisUser();
        }
        if (relationships.blocks(targetId, actorId)) {
            throw SocialException.requestNotAllowed();
        }
        if (relationships.areFriends(actorId, targetId)) {
            return new RelationshipView(target, RelationshipType.FRIEND, now);
        }
        if (relationships.requestExists(targetId, actorId)) {
            relationships.deleteRequest(targetId, actorId);
            relationships.insertFriendship(actorId, targetId, now);
            notice(actorId, targetId);
            return new RelationshipView(target, RelationshipType.FRIEND, now);
        }
        if (!relationships.requestExists(actorId, targetId)) {
            relationships.insertRequest(actorId, targetId, now);
            notice(actorId, targetId);
        }
        return new RelationshipView(target, RelationshipType.OUTGOING, now);
    }

    /** Blocks the target: ends the friendship and pending requests both ways. Idempotent. */
    @Transactional
    public RelationshipView block(UUID actorId, UUID targetId) {
        UserSummary target = requireOther(actorId, targetId);
        locks.lock(PAIR, actorId, targetId);
        Instant now = clock.instant();
        relationships.deleteFriendship(actorId, targetId);
        relationships.deleteRequest(actorId, targetId);
        relationships.deleteRequest(targetId, actorId);
        relationships.insertBlock(actorId, targetId, now);
        notice(actorId, targetId);
        return new RelationshipView(target, RelationshipType.BLOCKED, now);
    }

    /** Unfriend, cancel an outgoing request, decline an incoming one or unblock. Idempotent. */
    @Transactional
    public void remove(UUID actorId, UUID targetId) {
        if (actorId.equals(targetId)) {
            throw SocialException.cannotTargetSelf();
        }
        locks.lock(PAIR, actorId, targetId);
        relationships.deleteFriendship(actorId, targetId);
        relationships.deleteRequest(actorId, targetId);
        relationships.deleteRequest(targetId, actorId);
        relationships.deleteBlock(actorId, targetId);
        notice(actorId, targetId);
    }

    /** For other modules (direct messages). */
    @Transactional(readOnly = true)
    public boolean areFriends(UUID a, UUID b) {
        return relationships.areFriends(a, b);
    }

    /** For other modules: a block in either direction forbids 1:1 direct messages. */
    @Transactional(readOnly = true)
    public boolean blockedEitherWay(UUID a, UUID b) {
        return relationships.blockedEitherWay(a, b);
    }

    private UserSummary requireOther(UUID actorId, UUID targetId) {
        if (actorId.equals(targetId)) {
            throw SocialException.cannotTargetSelf();
        }
        UserSummary target = accounts.summaries(List.of(targetId)).get(targetId);
        if (target == null) {
            throw SocialException.userNotFound();
        }
        return target;
    }

    private void notice(UUID a, UUID b) {
        events.publishEvent(new UserNotice(Set.of(a, b), UserNotice.RELATIONSHIPS));
    }
}
