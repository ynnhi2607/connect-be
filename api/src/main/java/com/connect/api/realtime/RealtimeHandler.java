package com.connect.api.realtime;

import com.connect.api.security.CurrentUser;
import com.connect.core.community.ChannelService;
import com.connect.core.community.dto.ChannelView;
import com.connect.core.messaging.ChannelEventService;
import com.connect.core.shared.error.DomainException;
import java.util.UUID;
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

    RealtimeHandler(ConnectionRegistry registry, ChannelService channels, ChannelEventService events,
            RealtimeProperties properties) {
        this.registry = registry;
        this.channels = channels;
        this.events = events;
        this.properties = properties;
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
        session.getAttributes().put(CONNECTION, connection.start());
        registry.closeIfSessionEnded(connection);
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
            default -> protocolError(connection, "unknown_type", "Unknown frame type.", null);
        }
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
