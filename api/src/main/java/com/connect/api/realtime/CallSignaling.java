package com.connect.api.realtime;

import com.connect.api.calls.CallProperties;
import com.connect.api.calls.CallStore;
import com.connect.api.calls.CallStore.Call;
import com.connect.api.ratelimit.RateLimitProperties;
import com.connect.api.ratelimit.RateLimiter;
import com.connect.core.community.DirectMessageService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.messaging.MessageService;
import com.connect.core.messaging.dto.CallSummary;
import com.connect.core.shared.error.DomainException;
import com.connect.stream.LiveChannels;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signalling for one-to-one WebRTC calls over the gateway socket. The server never touches media: it
 * authorises the call, keeps its state (in Redis, see {@link CallStore}) and relays SDP offers/answers
 * and ICE candidates between exactly the two sockets in the call.
 *
 * <ul>
 *   <li>{@code call.start}: only in a 1:1 conversation, never across a block, rate limited, one call per
 *       person; the callee's every socket rings ({@code call.incoming}).
 *   <li>{@code call.accept}: the first socket to answer wins; the callee's other sockets stop ringing.
 *   <li>{@code call.signal}: forwarded only between the caller's and the answering socket.
 *   <li>{@code call.decline} / {@code call.hangup}, ring timeout, or a party's socket closing end the call
 *       for both people ({@code call.ended} with a reason).
 * </ul>
 *
 * Frames reach the right socket on any node through {@code relay:calls}. When a call ends, its outcome
 * (answered with its duration, missed or declined) is posted in the conversation as a CALL message.
 */
@Component
class CallSignaling {

    private static final Logger log = LoggerFactory.getLogger(CallSignaling.class);

    private final CallStore store;
    private final CallProperties properties;
    private final DirectMessageService directMessages;
    private final PresenceTracker presence;
    private final RateLimiter limiter;
    private final RateLimitProperties limits;
    private final ConnectionRegistry registry;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final MessageService messages;
    private final Clock clock;
    private final ScheduledExecutorService timeouts =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("call-timeouts").daemon().factory());

    CallSignaling(CallStore store, CallProperties properties, DirectMessageService directMessages,
            PresenceTracker presence, RateLimiter limiter, RateLimitProperties limits, ConnectionRegistry registry,
            StringRedisTemplate redis, JsonMapper json, MessageService messages, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.directMessages = directMessages;
        this.presence = presence;
        this.limiter = limiter;
        this.limits = limits;
        this.registry = registry;
        this.redis = redis;
        this.json = json;
        this.messages = messages;
        this.clock = clock;
    }

    @PreDestroy
    void stop() {
        timeouts.shutdownNow();
    }

    void handle(ClientConnection connection, String type, JsonNode frame) {
        try {
            switch (type) {
                case "call.start" -> start(connection, frame);
                case "call.accept" -> withCall(connection, frame, call -> accept(connection, call));
                case "call.decline" -> withCall(connection, frame, call -> decline(connection, call));
                case "call.hangup" -> withCall(connection, frame, call -> hangup(connection, call));
                case "call.signal" -> withCall(connection, frame, call -> signal(connection, call, frame.path("payload")));
                default -> error(connection, "unknown_type", "Unknown frame type.", null);
            }
        } catch (DataAccessException unavailable) {
            log.warn("Call signalling unavailable: {}", unavailable.getMessage());
            error(connection, "service_unavailable", "Calls are temporarily unavailable.", null);
        }
    }

    /** A party's socket closed: the call cannot continue on it. */
    void connectionClosed(ClientConnection connection) {
        try {
            store.currentCallOf(connection.userId())
                    .filter(call -> connection.id().equals(call.callerConnection())
                            || connection.id().equals(call.calleeConnection()))
                    .ifPresent(call -> end(call, null, "disconnected"));
        } catch (DataAccessException unavailable) {
            log.debug("Could not end calls of closed socket {}", connection.id(), unavailable);
        }
    }

    private void start(ClientConnection connection, JsonNode frame) {
        UUID channelId;
        try {
            channelId = UUID.fromString(frame.path("channelId").asString(""));
        } catch (IllegalArgumentException invalid) {
            error(connection, "invalid_channel_id", "channelId must be a UUID.", null);
            return;
        }
        if (limits.enabled() && !limiter.charge("call-start", connection.userId().toString()).allowed()) {
            error(connection, "rate_limited", "Too many calls. Try again shortly.", channelId);
            return;
        }
        UserSummary peer;
        try {
            peer = directMessages.callPeer(connection.userId(), channelId);
        } catch (DomainException denied) {
            error(connection, denied.code(), denied.getMessage(), channelId);
            return;
        }
        boolean video = frame.path("video").asBoolean(false);
        Call call = new Call(UUID.randomUUID(), channelId, connection.userId(), connection.id(), peer.id(), "",
                "ringing", video, 0);
        switch (store.start(call, properties.ringTimeout().plusSeconds(15))) {
            case CALLER_BUSY -> error(connection, "already_in_call", "You are already in a call.", channelId);
            case CALLEE_BUSY -> toConnection(connection, frame("call.ended", call, Map.of("reason", "busy")));
            case OK -> {
                toConnection(connection, frame("call.ringing", call, Map.of("peer", person(peer))));
                if (PresenceTracker.OFFLINE.equals(presence.statuses(List.of(peer.id())).get(peer.id()))) {
                    end(call, null, "unavailable");
                    return;
                }
                route(peer.id(), null, null, frame("call.incoming", call,
                        Map.of("from", Map.of("id", connection.userId(), "displayName", connection.displayName()))));
                timeouts.schedule(() -> timeout(call), properties.ringTimeout().toMillis(), TimeUnit.MILLISECONDS);
            }
        }
    }

    private void accept(ClientConnection connection, Call call) {
        if (!call.calleeId().equals(connection.userId()) || !store.accept(call, connection.id(), properties.maxDuration(), clock.millis())) {
            error(connection, "call_not_found", "This call is no longer ringing.", null);
            return;
        }
        String accepted = frame("call.accepted", call, Map.of());
        route(call.callerId(), call.callerConnection(), null, accepted);
        toConnection(connection, accepted);
        // The callee's other tabs and devices stop ringing.
        route(call.calleeId(), null, connection.id(), frame("call.ended", call, Map.of("reason", "answered_elsewhere")));
    }

    private void decline(ClientConnection connection, Call call) {
        if (!call.calleeId().equals(connection.userId())) {
            error(connection, "call_not_found", "No such call.", null);
            return;
        }
        end(call, "ringing", "declined");
    }

    private void hangup(ClientConnection connection, Call call) {
        boolean party = connection.id().equals(call.callerConnection())
                || connection.id().equals(call.calleeConnection())
                || (call.ringing() && connection.userId().equals(call.calleeId()));
        if (!party) {
            error(connection, "call_not_found", "No such call.", null);
            return;
        }
        end(call, null, call.ringing() && connection.userId().equals(call.callerId()) ? "cancelled" : "hangup");
    }

    /** Relays SDP or ICE to the other party's socket only, and only while the call is active. */
    private void signal(ClientConnection connection, Call call, JsonNode payload) {
        if (!payload.isObject() || payload.toString().length() > properties.maxSignalBytes()) {
            error(connection, "invalid_signal", "payload must be an object of at most "
                    + properties.maxSignalBytes() + " bytes.", null);
            return;
        }
        if (!call.active()) {
            error(connection, "call_not_found", "The call is not active.", null);
            return;
        }
        Map<String, Object> extra = Map.of("payload", payload);
        if (connection.id().equals(call.callerConnection())) {
            route(call.calleeId(), call.calleeConnection(), null, frame("call.signal", call, extra));
        } else if (connection.id().equals(call.calleeConnection())) {
            route(call.callerId(), call.callerConnection(), null, frame("call.signal", call, extra));
        } else {
            error(connection, "call_not_found", "No such call.", null);
        }
    }

    private void timeout(Call call) {
        try {
            end(call, "ringing", "timeout");
        } catch (DataAccessException unavailable) {
            log.debug("Call timeout skipped (keys expire on their own)", unavailable);
        }
    }

    /** Ends the call once (whoever comes first) and tells every socket of both people. */
    private void end(Call call, String requiredState, String reason) {
        store.end(call, requiredState).ifPresent(ended -> {
            String frame = frame("call.ended", ended, Map.of("reason", reason));
            route(ended.callerId(), null, null, frame);
            route(ended.calleeId(), null, null, frame);
            postSummary(ended, reason);
        });
    }

    /** Leaves a trace of the call in the conversation, like Discord's "started a call that lasted 5 minutes". */
    private void postSummary(Call ended, String reason) {
        CallSummary summary;
        if (ended.active() && ended.acceptedAt() > 0) {
            int seconds = (int) Math.max(0, (clock.millis() - ended.acceptedAt()) / 1000);
            summary = new CallSummary(CallSummary.COMPLETED, ended.video(), seconds);
        } else {
            summary = new CallSummary("declined".equals(reason) ? CallSummary.DECLINED : CallSummary.MISSED,
                    ended.video(), null);
        }
        try {
            messages.postCallSummary(ended.callerId(), ended.channelId(), ended.id(), summary);
        } catch (RuntimeException failed) {
            // The call itself already ended for both people; a missing summary is not worth failing for.
            log.warn("Could not post the summary of call {}: {}", ended.id(), failed.getMessage());
        }
    }

    private void withCall(ClientConnection connection, JsonNode frame, java.util.function.Consumer<Call> action) {
        UUID callId;
        try {
            callId = UUID.fromString(frame.path("callId").asString(""));
        } catch (IllegalArgumentException invalid) {
            error(connection, "invalid_call_id", "callId must be a UUID.", null);
            return;
        }
        store.get(callId).ifPresentOrElse(action,
                () -> error(connection, "call_not_found", "This call has ended.", null));
    }

    private String frame(String type, Call call, Map<String, Object> extra) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", type);
        frame.put("callId", call.id());
        frame.put("channelId", call.channelId());
        frame.put("video", call.video());
        frame.putAll(extra);
        return json.writeValueAsString(frame);
    }

    private static Map<String, Object> person(UserSummary user) {
        return Map.of("id", user.id(), "displayName", user.displayName());
    }

    private static void toConnection(ClientConnection connection, String frame) {
        connection.offer(Frame.durable(frame));
    }

    private static void error(ClientConnection connection, String code, String message, UUID channelId) {
        connection.offer(Frame.durable(Frames.error(code, message, channelId)));
    }

    /**
     * Sends a frame to one user's sockets on every node: one socket ({@code connectionId}), or all of them
     * except {@code exceptConnectionId}.
     */
    private void route(UUID userId, String connectionId, String exceptConnectionId, String frame) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("userId", userId);
        envelope.put("connectionId", connectionId == null ? "" : connectionId);
        envelope.put("exceptConnectionId", exceptConnectionId == null ? "" : exceptConnectionId);
        envelope.put("frame", frame);
        try {
            redis.convertAndSend(LiveChannels.CALLS, json.writeValueAsString(envelope));
        } catch (RuntimeException unavailable) {
            registry.deliverToUser(userId, connectionId, exceptConnectionId, Frame.durable(frame));
        }
    }

}
