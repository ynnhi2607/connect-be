package com.connect.api.realtime;

import com.connect.api.security.HttpSessionEnded;
import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.messaging.dto.ChannelEventCommitted;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Bridges committed domain changes to local sockets. Runs after commit, so nothing that rolled back is
 * ever announced, and only enqueues (non-blocking). Phase 3 replaces the in-process hop with the
 * transactional outbox, Kafka and Redis fan-out so events also reach sockets on other nodes.
 */
@Component
class RealtimeRelay {

    private final ConnectionRegistry registry;

    RealtimeRelay(ConnectionRegistry registry) {
        this.registry = registry;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(ChannelEventCommitted committed) {
        registry.deliver(committed.event().channelId(), Frame.durable(Frames.event(committed.event())));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(AccessRevoked revoked) {
        switch (revoked) {
            case AccessRevoked.MemberRemoved removed ->
                    registry.revokeMember(removed.serverId(), removed.userId(), "access_revoked");
            case AccessRevoked.ServerDeleted deleted -> registry.dropServer(deleted.serverId(), "server_deleted");
            case AccessRevoked.ChannelDeleted deleted -> registry.dropChannel(deleted.channelId(), "channel_deleted");
        }
    }

    @EventListener
    void on(HttpSessionEnded ended) {
        registry.closeHttpSession(ended.sessionId());
    }
}
