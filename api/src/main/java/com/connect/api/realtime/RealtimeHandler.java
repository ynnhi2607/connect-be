package com.connect.api.realtime;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.ChannelService;
import com.connect.core.community.CommunityDirectory;
import com.connect.core.community.dto.ChannelView;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.messaging.ChannelEventService;
import com.connect.core.shared.error.DomainException;
import com.connect.stream.LiveChannels;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Native WebSocket endpoint {@code /ws/v1}. The handshake is authenticated by the session cookie and
 * restricted to allowed origins (see {@link WebSocketConfig}); every subscription is authorised against
 * the database, and access is checked again after the route is registered so a revocation that
 * committed in between cannot leave a stale subscription behind.
 *
 * <p>Subscribe protocol: the server answers {@code subscribed} only after the local route exists, with
 * the authoritative head. Events committed after that are pushed live; the client fetches
 * {@code (after, head]} through the events API and merges by sequence.
 */
@Component
class RealtimeHandler extends TextWebSocketHandler {

    private static final String CONNECTION = ClientConnection.class.getName();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConnectionRegistry registry;
    private final ChannelService channels;
    private final ChannelEventService events;
    private final RealtimeProperties properties;
    private final AccountService accounts;
    private final CommunityDirectory directory;
    private final PresenceTracker presence;
    private final StringRedisTemplate redis;
    private final CallSignaling calls;

    RealtimeHandler(ConnectionRegistry registry, ChannelService channels, ChannelEventService events,
            RealtimeProperties properties, AccountService accounts, CommunityDirectory directory,
            PresenceTracker presence, StringRedisTemplate redis, CallSignaling calls) {
        this.registry = registry;
        this.channels = channels;
        this.events = events;
        this.properties = properties;
        this.accounts = accounts;
        this.directory = directory;
        this.presence = presence;
        this.redis = redis;
        this.calls = calls;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (!(session.getPrincipal() instanceof Authentication authentication)
                || !(authentication.getPrincipal() instanceof CurrentUser user)) {
            session.close(CloseCodes.SESSION_ENDED);
            return;
        }
        String httpSessionId = (String) session.getAttributes().get(HttpSessionHandshakeInterceptor.HTTP_SESSION_ID_ATTR_NAME);
        ClientConnection connection = new ClientConnection(session, user.id(), httpSessionId,
                properties.maxQueuedFrames(), properties.maxQueuedBytes());
        if (!registry.register(connection)) {
            session.close(CloseCodes.TOO_MANY_CONNECTIONS);
            return;
        }
        UserSummary profile = accounts.summaries(List.of(user.id())).get(user.id());
        connection.displayName(profile == null ? "" : profile.displayName());
        session.getAttributes().put(CONNECTION, connection.start());
        registry.closeIfSessionEnded(connection);
        presence.connected(connection);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ClientConnection connection = (ClientConnection) session.getAttributes().get(CONNECTION);
        if (connection == null) {
            return;
        }
        connection.touch();
        JsonNode frame;
        try {
            frame = JSON.readTree(message.getPayload());
        } catch (JacksonException malformed) {
            protocolError(connection, "invalid_frame", "Frames must be JSON objects.", null);
            return;
        }
        switch (frame.path("type").asString("")) {
            case "ping" -> connection.offer(Frame.durable(Frames.pong()));
            case "subscribe" -> subscribe(connection, frame);
            case "unsubscribe" -> withChannel(connection, frame, channelId -> registry.unsubscribe(connection, channelId));
            case "watch" -> watch(connection, frame);
            case "typing" -> withChannel(connection, frame, channelId -> typing(connection, channelId));
            case "call.start", "call.accept", "call.decline", "call.hangup", "call.signal" ->
                    calls.handle(connection, frame.path("type").asString(), frame);
            default -> protocolError(connection, "unknown_type", "Unknown frame type.", null);
        }
    }

    /**
     * Replaces what this socket watches: servers (for "new message in a channel" activity) and people
     * (for presence). Only servers the user belongs to and people they may see (friends, server mates,
     * direct message partners) are accepted; the reply lists the accepted servers and current presence.
     */
    private void watch(ClientConnection connection, JsonNode frame) {
        Set<UUID> servers;
        Set<UUID> users;
        try {
            servers = uuids(frame.path("servers"));
            users = uuids(frame.path("users"));
        } catch (IllegalArgumentException invalid) {
            protocolError(connection, "invalid_watch", "servers and users must be arrays of UUIDs.", null);
            return;
        }
        if (servers.size() > properties.maxWatched() || users.size() > properties.maxWatched()) {
            protocolError(connection, "too_many_watched", "Watch at most " + properties.maxWatched() + " of each.", null);
            return;
        }
        Set<UUID> allowedServers = directory.memberServers(connection.userId(), servers);
        Set<UUID> allowedUsers = new HashSet<>(directory.visiblePeople(connection.userId(), users));
        if (users.contains(connection.userId())) {
            allowedUsers.add(connection.userId());
        }
        connection.watch(allowedServers, allowedUsers);
        Map<UUID, String> statuses = presence.statuses(allowedUsers);
        statuses.forEach(connection::presenceChanged);
        connection.offer(Frame.durable(Frames.watching(allowedServers, statuses)));
    }

    /** Ephemeral, throttled, never stored; only for channels this socket is subscribed to. */
    private void typing(ClientConnection connection, UUID channelId) {
        if (!connection.subscriptions().containsKey(channelId)
                || !connection.allowTyping(channelId, properties.typingInterval().toNanos())) {
            return;
        }
        Map<String, Object> signal = Map.of("channelId", channelId, "userId", connection.userId(),
                "displayName", connection.displayName());
        try {
            redis.convertAndSend(LiveChannels.TYPING, JSON.writeValueAsString(signal));
        } catch (RuntimeException unavailable) {
            registry.deliverTyping(channelId, connection.userId(),
                    Frame.ephemeral(Frames.typing(channelId, connection.userId(), connection.displayName())));
        }
    }

    private static Set<UUID> uuids(JsonNode array) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (array.isMissingNode() || array.isNull()) {
            return ids;
        }
        if (!array.isArray()) {
            throw new IllegalArgumentException("not an array");
        }
        array.forEach(item -> ids.add(UUID.fromString(item.asString())));
        return ids;
    }

    private void subscribe(ClientConnection connection, JsonNode frame) {
        withChannel(connection, frame, channelId -> {
            if (!connection.subscriptions().containsKey(channelId)
                    && connection.subscriptions().size() >= properties.maxSubscriptionsPerConnection()) {
                connection.offer(Frame.durable(Frames.error("too_many_subscriptions",
                        "Unsubscribe from a channel first.", channelId)));
                return;
            }
            try {
                ChannelView channel = channels.get(connection.userId(), channelId);
                registry.subscribe(connection, channelId,
                        channel.serverId() == null ? ConnectionRegistry.NO_SERVER : channel.serverId());
                // Read the head only after the route exists (no gap), and re-check access in the same call.
                long head = events.head(connection.userId(), channelId);
                connection.offer(Frame.durable(Frames.subscribed(channelId, head)));
            } catch (DomainException denied) {
                registry.unsubscribe(connection, channelId);
                connection.offer(Frame.durable(Frames.error(denied.code(), denied.getMessage(), channelId)));
            }
        });
    }

    private void withChannel(ClientConnection connection, JsonNode frame, java.util.function.Consumer<UUID> action) {
        try {
            action.accept(UUID.fromString(frame.path("channelId").asString("")));
        } catch (IllegalArgumentException invalid) {
            protocolError(connection, "invalid_channel_id", "channelId must be a UUID.", null);
        }
    }

    private void protocolError(ClientConnection connection, String code, String message, UUID channelId) {
        connection.offer(Frame.durable(Frames.error(code, message, channelId)));
        if (connection.recordProtocolError() > properties.maxProtocolErrors()) {
            connection.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ClientConnection connection = (ClientConnection) session.getAttributes().remove(CONNECTION);
        if (connection != null) {
            connection.close(status);
            registry.unregister(connection);
            presence.disconnected(connection);
            calls.connectionClosed(connection);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        ClientConnection connection = (ClientConnection) session.getAttributes().get(CONNECTION);
        if (connection != null) {
            connection.close(CloseStatus.SERVER_ERROR);
        }
    }
}
