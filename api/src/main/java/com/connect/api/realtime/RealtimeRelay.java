package com.connect.api.realtime;

import com.connect.api.security.HttpSessionEnded;
import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.shared.event.UserNotice;
import com.connect.stream.LiveChannels;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Propagates access changes to the gateways. A revocation committed on one node must close
 * subscriptions on every node, so it is broadcast on {@code relay:control} after commit and applied by
 * {@link LiveEventSubscriber} on each node (this one included). If Redis is unavailable it is at least
 * applied locally; sockets elsewhere then lose access at their next subscribe or catch-up, which are
 * authorised against the database. Channel events themselves travel through the outbox, not through here.
 */
@Component
class RealtimeRelay {

    private static final Logger log = LoggerFactory.getLogger(RealtimeRelay.class);

    private final ConnectionRegistry registry;
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    RealtimeRelay(ConnectionRegistry registry, StringRedisTemplate redis, JsonMapper json) {
        this.registry = registry;
        this.redis = redis;
        this.json = json;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(AccessRevoked revoked) {
        try {
            redis.convertAndSend(LiveChannels.CONTROL, json.writeValueAsString(toMessage(revoked)));
        } catch (RuntimeException unavailable) {
            log.warn("Could not broadcast {}; applying it on this node only", revoked, unavailable);
            apply(registry, revoked);
        }
    }

    /** Broadcast after commit; every node forwards the hint to the users' local sockets. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(UserNotice notice) {
        try {
            redis.convertAndSend(LiveChannels.HINTS, json.writeValueAsString(
                    Map.of("topic", notice.topic(), "userIds", notice.userIds())));
        } catch (RuntimeException unavailable) {
            log.debug("Could not broadcast {}; applying it on this node only", notice, unavailable);
            registry.notifyUsers(notice.userIds(), Frame.ephemeral(Frames.hint(notice.topic())));
        }
    }

    @EventListener
    void on(HttpSessionEnded ended) {
        // Local sockets close now; sockets of this session on other nodes close at their periodic
        // session check (the session no longer exists in Redis).
        registry.closeHttpSession(ended.sessionId());
    }

    static void apply(ConnectionRegistry registry, AccessRevoked revoked) {
        switch (revoked) {
            case AccessRevoked.MemberRemoved removed ->
                    registry.revokeMember(removed.serverId(), removed.userId(), "access_revoked");
            case AccessRevoked.ServerDeleted deleted -> registry.dropServer(deleted.serverId(), "server_deleted");
            case AccessRevoked.ChannelDeleted deleted -> registry.dropChannel(deleted.channelId(), "channel_deleted");
            case AccessRevoked.ParticipantRemoved removed ->
                    registry.revokeChannelMember(removed.channelId(), removed.userId(), "access_revoked");
        }
    }

    static Map<String, Object> toMessage(AccessRevoked revoked) {
        Map<String, Object> message = new LinkedHashMap<>();
        switch (revoked) {
            case AccessRevoked.MemberRemoved removed -> {
                message.put("kind", "member_removed");
                message.put("serverId", removed.serverId());
                message.put("userId", removed.userId());
            }
            case AccessRevoked.ServerDeleted deleted -> {
                message.put("kind", "server_deleted");
                message.put("serverId", deleted.serverId());
            }
            case AccessRevoked.ChannelDeleted deleted -> {
                message.put("kind", "channel_deleted");
                message.put("serverId", deleted.serverId());
                message.put("channelId", deleted.channelId());
            }
            case AccessRevoked.ParticipantRemoved removed -> {
                message.put("kind", "participant_removed");
                message.put("channelId", removed.channelId());
                message.put("userId", removed.userId());
            }
        }
        return message;
    }
}
