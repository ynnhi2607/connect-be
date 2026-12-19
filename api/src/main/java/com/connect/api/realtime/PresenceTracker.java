package com.connect.api.realtime;

import com.connect.stream.LiveChannels;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Who is online, across all nodes. Each user has a Redis sorted set {@code presence:{userId}} whose
 * members are their open sockets, scored with an expiry time that every node refreshes for its own
 * sockets. A user is online while any member has not expired, so a node that crashes without saying
 * goodbye only leaves its sockets "online" until their score expires.
 *
 * <p>Transitions (first socket opened, last socket closed) are detected atomically by Lua scripts and
 * broadcast on {@code relay:presence}. Crash expiries produce no transition message; gateways repair
 * them by periodically re-reading the presence of the people their sockets watch
 * ({@link ConnectionRegistry#reconcilePresence}).
 *
 * <p>Presence is best effort: if Redis is unavailable, it is logged and people simply look offline.
 */
@Component
class PresenceTracker {

    static final String ONLINE = "online";
    static final String OFFLINE = "offline";
    private static final Logger log = LoggerFactory.getLogger(PresenceTracker.class);

    /** Drops expired sockets, returns how many were live before adding this one. */
    private static final RedisScript<Long> CONNECT = RedisScript.of("""
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
            local before = redis.call('ZCARD', KEYS[1])
            redis.call('ZADD', KEYS[1], ARGV[2], ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return before""", Long.class);

    /** Removes the socket and expired ones, returns how many remain live. */
    private static final RedisScript<Long> DISCONNECT = RedisScript.of("""
            redis.call('ZREM', KEYS[1], ARGV[2])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
            return redis.call('ZCARD', KEYS[1])""", Long.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final RealtimeProperties properties;
    private final Clock clock;

    PresenceTracker(StringRedisTemplate redis, JsonMapper json, RealtimeProperties properties, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.properties = properties;
        this.clock = clock;
    }

    void connected(ClientConnection connection) {
        try {
            long now = clock.millis();
            Long before = redis.execute(CONNECT, List.of(key(connection.userId())), Long.toString(now),
                    Long.toString(now + properties.presenceTtl().toMillis()), connection.id(),
                    Long.toString(properties.presenceTtl().toMillis() * 2));
            if (before != null && before == 0) {
                publish(connection.userId(), ONLINE);
            }
        } catch (DataAccessException unavailable) {
            log.debug("Presence unavailable on connect", unavailable);
        }
    }

    void disconnected(ClientConnection connection) {
        try {
            Long remaining = redis.execute(DISCONNECT, List.of(key(connection.userId())),
                    Long.toString(clock.millis()), connection.id());
            if (remaining != null && remaining == 0) {
                publish(connection.userId(), OFFLINE);
            }
        } catch (DataAccessException unavailable) {
            log.debug("Presence unavailable on disconnect", unavailable);
        }
    }

    /** Extends the expiry of this node's sockets (one pipelined round trip). */
    void refresh(Collection<ClientConnection> connections) {
        if (connections.isEmpty()) {
            return;
        }
        long expiresAt = clock.millis() + properties.presenceTtl().toMillis();
        long keyTtl = properties.presenceTtl().toMillis() * 2;
        try {
            redis.executePipelined(new SessionCallback<Object>() {
                @Override
                @SuppressWarnings("unchecked")
                public <K, V> Object execute(RedisOperations<K, V> operations) {
                    var ops = (RedisOperations<String, String>) operations;
                    for (ClientConnection connection : connections) {
                        String key = key(connection.userId());
                        ops.opsForZSet().add(key, connection.id(), expiresAt);
                        ops.expire(key, Duration.ofMillis(keyTtl));
                    }
                    return null;
                }
            });
        } catch (DataAccessException unavailable) {
            log.debug("Presence refresh failed", unavailable);
        }
    }

    /** Current status of each user (offline when unknown or when Redis is unavailable). */
    Map<UUID, String> statuses(Collection<UUID> userIds) {
        Map<UUID, String> statuses = new HashMap<>();
        if (userIds.isEmpty()) {
            return statuses;
        }
        List<UUID> ordered = new ArrayList<>(userIds);
        long now = clock.millis();
        try {
            List<Object> counts = redis.executePipelined(new SessionCallback<Object>() {
                @Override
                @SuppressWarnings("unchecked")
                public <K, V> Object execute(RedisOperations<K, V> operations) {
                    var ops = (RedisOperations<String, String>) operations;
                    ordered.forEach(id -> ops.opsForZSet().count(key(id), now, Double.POSITIVE_INFINITY));
                    return null;
                }
            });
            for (int i = 0; i < ordered.size(); i++) {
                boolean online = counts.get(i) instanceof Long count && count > 0;
                statuses.put(ordered.get(i), online ? ONLINE : OFFLINE);
            }
        } catch (DataAccessException unavailable) {
            log.debug("Presence lookup failed", unavailable);
            ordered.forEach(id -> statuses.put(id, OFFLINE));
        }
        return statuses;
    }

    private void publish(UUID userId, String status) {
        redis.convertAndSend(LiveChannels.PRESENCE,
                json.writeValueAsString(Map.of("userId", userId, "status", status)));
    }

    private static String key(UUID userId) {
        return "presence:" + userId;
    }
}
