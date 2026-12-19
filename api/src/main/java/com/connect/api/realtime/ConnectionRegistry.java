package com.connect.api.realtime;

import com.connect.core.community.CommunityDirectory;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * Local routing table of this node: which sockets are subscribed to which channels. Phase 3 adds a
 * cross-node fan-out in front of it; the routing itself stays local.
 */
@Component
class ConnectionRegistry {

    /** Stands in for the server of direct message subscriptions (the map cannot hold null). */
    static final UUID NO_SERVER = new UUID(0, 0);

    private static final Logger log = LoggerFactory.getLogger(ConnectionRegistry.class);
    private static final int AUDIT_BATCH = 1_000;

    private final Map<String, ClientConnection> connections = new ConcurrentHashMap<>();
    private final Map<UUID, Set<ClientConnection>> byChannel = new ConcurrentHashMap<>();
    private final RealtimeProperties properties;
    private final ObjectProvider<SessionRepository<?>> sessions;
    private final PresenceTracker presence;
    private final CommunityDirectory directory;

    ConnectionRegistry(RealtimeProperties properties, ObjectProvider<SessionRepository<?>> sessions,
            PresenceTracker presence, CommunityDirectory directory) {
        this.properties = properties;
        this.sessions = sessions;
        this.presence = presence;
        this.directory = directory;
    }

    /** @return false when the user already has the maximum number of sockets */
    synchronized boolean register(ClientConnection connection) {
        long open = connections.values().stream().filter(c -> c.userId().equals(connection.userId())).count();
        if (open >= properties.maxConnectionsPerUser()) {
            return false;
        }
        connections.put(connection.id(), connection);
        return true;
    }

    void unregister(ClientConnection connection) {
        connections.remove(connection.id());
        connection.subscriptions().keySet().forEach(channelId -> removeRoute(channelId, connection));
        connection.subscriptions().clear();
    }

    void subscribe(ClientConnection connection, UUID channelId, UUID serverId) {
        connection.subscriptions().put(channelId, serverId);
        byChannel.computeIfAbsent(channelId, id -> ConcurrentHashMap.newKeySet()).add(connection);
    }

    void unsubscribe(ClientConnection connection, UUID channelId) {
        connection.subscriptions().remove(channelId);
        removeRoute(channelId, connection);
    }

    /** Enqueues one frame for every local subscriber; never blocks. @return number of sockets reached */
    int deliver(UUID channelId, Frame frame) {
        Set<ClientConnection> subscribers = byChannel.get(channelId);
        if (subscribers == null) {
            return 0;
        }
        int delivered = 0;
        for (ClientConnection connection : subscribers) {
            if (connection.offer(frame)) {
                delivered++;
            }
        }
        return delivered;
    }

    /** Forwards "new message in a channel" to sockets watching that server. */
    void deliverActivity(UUID serverId, Frame frame) {
        connections.values().stream().filter(c -> c.watchedServers().contains(serverId)).forEach(c -> c.offer(frame));
    }

    /** Forwards a typing signal to the channel's subscribers, except the typist's own sockets. */
    void deliverTyping(UUID channelId, UUID typistId, Frame frame) {
        Set<ClientConnection> subscribers = byChannel.get(channelId);
        if (subscribers != null) {
            subscribers.stream().filter(c -> !c.userId().equals(typistId)).forEach(c -> c.offer(frame));
        }
    }

    /** A presence transition from any node: pushed to local sockets watching that person, once. */
    void presenceChanged(UUID userId, String status) {
        for (ClientConnection connection : connections.values()) {
            if (connection.watchedUsers().contains(userId) && connection.presenceChanged(userId, status)) {
                connection.offer(Frame.ephemeral(Frames.presence(userId, status)));
            }
        }
    }

    /**
     * Keeps this node's sockets alive in the presence store and repairs missed transitions (a node that
     * crashed never announced its users going offline): re-reads everyone watched here and pushes only
     * differences.
     */
    @Scheduled(fixedDelayString = "${app.realtime.presence-refresh-interval:20s}")
    void presenceTick() {
        presence.refresh(connections.values());
        reconcilePresence();
    }

    void reconcilePresence() {
        Set<UUID> watched = new HashSet<>();
        connections.values().forEach(c -> watched.addAll(c.watchedUsers()));
        presence.statuses(watched).forEach(this::presenceChanged);
    }

    /**
     * Re-checks every live subscription and watched server against the database and ends those that lost
     * access. Revocations are normally pushed (relay:control) the moment they commit, but Pub/Sub can drop
     * a message; this bounds how long a stale subscription can survive to one interval.
     */
    @Scheduled(fixedDelayString = "${app.realtime.subscription-audit-interval:30s}")
    void auditSubscriptions() {
        List<CommunityDirectory.Access> live = new ArrayList<>();
        connections.values().forEach(c -> c.subscriptions().keySet()
                .forEach(channelId -> live.add(new CommunityDirectory.Access(c.userId(), channelId))));
        try {
            for (int from = 0; from < live.size(); from += AUDIT_BATCH) {
                List<CommunityDirectory.Access> batch = live.subList(from, Math.min(live.size(), from + AUDIT_BATCH));
                Set<CommunityDirectory.Access> allowed = directory.stillReadable(batch);
                batch.stream().filter(access -> !allowed.contains(access))
                        .forEach(stale -> revokeChannelMember(stale.channelId(), stale.userId(), "access_revoked"));
            }
            for (ClientConnection connection : connections.values()) {
                Set<UUID> watched = Set.copyOf(connection.watchedServers());
                if (!watched.isEmpty()) {
                    connection.watchedServers().retainAll(directory.memberServers(connection.userId(), watched));
                }
            }
        } catch (DataAccessException unavailable) {
            log.warn("Subscription audit skipped: {}", unavailable.getMessage());
        }
    }

    /** Ends the user's subscriptions to channels of a server they no longer belong to. */
    void revokeMember(UUID serverId, UUID userId, String reason) {
        drop(c -> c.userId().equals(userId), serverId::equals, reason);
        connections.values().stream().filter(c -> c.userId().equals(userId))
                .forEach(c -> c.watchedServers().remove(serverId));
    }

    /** Ends one user's subscription to one channel (removed from a group direct message). */
    void revokeChannelMember(UUID channelId, UUID userId, String reason) {
        for (ClientConnection connection : connections.values()) {
            if (connection.userId().equals(userId) && connection.subscriptions().containsKey(channelId)) {
                unsubscribe(connection, channelId);
                connection.offer(Frame.durable(Frames.unsubscribed(channelId, reason)));
            }
        }
    }

    /**
     * Call signalling: one socket of a user ({@code connectionId}), or all their sockets except
     * {@code exceptConnectionId}; empty strings mean "no restriction".
     */
    void deliverToUser(UUID userId, String connectionId, String exceptConnectionId, Frame frame) {
        connections.values().stream()
                .filter(c -> c.userId().equals(userId))
                .filter(c -> connectionId == null || connectionId.isEmpty() || c.id().equals(connectionId))
                .filter(c -> exceptConnectionId == null || !c.id().equals(exceptConnectionId))
                .forEach(c -> c.offer(frame));
    }

    /** Sends an ephemeral hint to every local socket of the given users. */
    void notifyUsers(java.util.Collection<UUID> userIds, Frame frame) {
        Set<UUID> targets = Set.copyOf(userIds);
        connections.values().stream().filter(c -> targets.contains(c.userId())).forEach(c -> c.offer(frame));
    }

    void dropServer(UUID serverId, String reason) {
        drop(c -> true, serverId::equals, reason);
        connections.values().forEach(c -> c.watchedServers().remove(serverId));
    }

    void dropChannel(UUID channelId, String reason) {
        Set<ClientConnection> subscribers = byChannel.remove(channelId);
        if (subscribers != null) {
            subscribers.forEach(connection -> {
                connection.subscriptions().remove(channelId);
                connection.offer(Frame.durable(Frames.unsubscribed(channelId, reason)));
            });
        }
    }

    void closeHttpSession(String httpSessionId) {
        connections.values().stream()
                .filter(c -> httpSessionId.equals(c.httpSessionId()))
                .forEach(c -> c.close(CloseCodes.SESSION_ENDED));
    }

    @Scheduled(fixedDelayString = "${app.realtime.idle-check-interval:15s}")
    void closeIdleConnections() {
        long limit = properties.idleTimeout().toNanos();
        connections.values().stream().filter(c -> c.idleLongerThan(limit)).forEach(c -> c.close(CloseCodes.IDLE));
    }

    /**
     * Closes sockets whose HTTP session no longer exists (logout on any node, expiry). Complements the
     * immediate close on local logout, which can miss a socket that registers concurrently.
     */
    @Scheduled(fixedDelayString = "${app.realtime.session-check-interval:30s}")
    void closeEndedSessions() {
        SessionRepository<?> repository = sessions.getIfAvailable();
        if (repository == null) {
            return;
        }
        connections.values().stream()
                .map(ClientConnection::httpSessionId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .filter(id -> repository.findById(id) == null)
                .forEach(this::closeHttpSession);
    }

    /** Called right after a socket registered: closes it if its session ended in the meantime. */
    void closeIfSessionEnded(ClientConnection connection) {
        SessionRepository<?> repository = sessions.getIfAvailable();
        if (repository != null && connection.httpSessionId() != null
                && repository.findById(connection.httpSessionId()) == null) {
            connection.close(CloseCodes.SESSION_ENDED);
        }
    }

    @PreDestroy
    void closeAll() {
        connections.values().forEach(c -> c.close(CloseStatus.GOING_AWAY));
    }

    int connectionCount() {
        return connections.size();
    }

    private void drop(Predicate<ClientConnection> who, Predicate<UUID> server, String reason) {
        for (ClientConnection connection : connections.values()) {
            if (!who.test(connection)) {
                continue;
            }
            connection.subscriptions().entrySet().stream()
                    .filter(subscription -> server.test(subscription.getValue()))
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(channelId -> {
                        unsubscribe(connection, channelId);
                        connection.offer(Frame.durable(Frames.unsubscribed(channelId, reason)));
                    });
        }
    }

    private void removeRoute(UUID channelId, ClientConnection connection) {
        byChannel.computeIfPresent(channelId, (id, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set;
        });
    }
}
