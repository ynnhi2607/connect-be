package com.connect.api.realtime;

import com.connect.core.community.dto.AccessRevoked;
import com.connect.stream.LiveChannels;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * This node's end of the fan-out: receives live events ({@code relay:live:*}) and control messages
 * ({@code relay:control}) from Redis Pub/Sub and hands them to the local {@link ConnectionRegistry}.
 *
 * <p>Messages are dispatched by one thread in arrival order (Redis keeps per-connection order), and the
 * registry only enqueues, so dispatch is cheap. The dispatch queue is bounded; on overflow messages are
 * dropped, which clients repair like any lost Pub/Sub message (head polling and catch-up).
 */
@Component
class LiveEventSubscriber implements MessageListener, SmartLifecycle, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LiveEventSubscriber.class);
    private static final int DISPATCH_QUEUE = 10_000;

    private final ConnectionRegistry registry;
    private final JsonMapper json;
    private final ThreadPoolTaskExecutor dispatcher = new ThreadPoolTaskExecutor();
    private final RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    private volatile boolean running;
    private boolean initialized;

    LiveEventSubscriber(ConnectionRegistry registry, RedisConnectionFactory connectionFactory, JsonMapper json) {
        this.registry = registry;
        this.json = json;
        dispatcher.setCorePoolSize(1);
        dispatcher.setMaxPoolSize(1);
        dispatcher.setQueueCapacity(DISPATCH_QUEUE);
        dispatcher.setThreadNamePrefix("realtime-fanout-");
        dispatcher.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        container.setConnectionFactory(connectionFactory);
        container.setTaskExecutor(dispatcher);
        container.setMessageListeners(Map.of(this,
                List.of(new PatternTopic(LiveChannels.LIVE_PATTERN), new ChannelTopic(LiveChannels.CONTROL),
                        new ChannelTopic(LiveChannels.HINTS), new ChannelTopic(LiveChannels.ACTIVITY),
                        new ChannelTopic(LiveChannels.PRESENCE), new ChannelTopic(LiveChannels.TYPING),
                        new ChannelTopic(LiveChannels.CALLS))));
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            if (channel.startsWith(LiveChannels.LIVE_PREFIX)) {
                UUID channelId = UUID.fromString(channel.substring(LiveChannels.LIVE_PREFIX.length()));
                registry.deliver(channelId, Frame.durable(Frames.event(body)));
            } else if (LiveChannels.CONTROL.equals(channel)) {
                RealtimeRelay.apply(registry, parseControl(json.readTree(body)));
            } else if (LiveChannels.ACTIVITY.equals(channel)) {
                JsonNode activity = json.readTree(body);
                UUID serverId = uuid(activity, "serverId");
                registry.deliverActivity(serverId,
                        Frame.ephemeral(Frames.activity(serverId, uuid(activity, "channelId"))));
            } else if (LiveChannels.PRESENCE.equals(channel)) {
                JsonNode change = json.readTree(body);
                registry.presenceChanged(uuid(change, "userId"), change.path("status").asString());
            } else if (LiveChannels.TYPING.equals(channel)) {
                JsonNode typing = json.readTree(body);
                UUID channelId = uuid(typing, "channelId");
                UUID userId = uuid(typing, "userId");
                registry.deliverTyping(channelId, userId, Frame.ephemeral(
                        Frames.typing(channelId, userId, typing.path("displayName").asString())));
            } else if (LiveChannels.CALLS.equals(channel)) {
                JsonNode envelope = json.readTree(body);
                registry.deliverToUser(uuid(envelope, "userId"), envelope.path("connectionId").asString(),
                        envelope.path("exceptConnectionId").asString(), Frame.durable(envelope.path("frame").asString()));
            } else if (LiveChannels.HINTS.equals(channel)) {
                JsonNode hint = json.readTree(body);
                List<UUID> userIds = new ArrayList<>();
                hint.path("userIds").forEach(id -> userIds.add(UUID.fromString(id.asString())));
                registry.notifyUsers(userIds, Frame.ephemeral(Frames.hint(hint.path("topic").asString())));
            }
        } catch (IllegalArgumentException | JacksonException malformed) {
            log.warn("Ignoring malformed message on {}", channel, malformed);
        }
    }

    private static AccessRevoked parseControl(JsonNode message) {
        return switch (message.path("kind").asString()) {
            case "member_removed" -> new AccessRevoked.MemberRemoved(uuid(message, "serverId"), uuid(message, "userId"));
            case "server_deleted" -> new AccessRevoked.ServerDeleted(uuid(message, "serverId"));
            case "channel_deleted" ->
                    new AccessRevoked.ChannelDeleted(uuid(message, "serverId"), uuid(message, "channelId"));
            case "participant_removed" ->
                    new AccessRevoked.ParticipantRemoved(uuid(message, "channelId"), uuid(message, "userId"));
            default -> throw new IllegalArgumentException("Unknown control message " + message.path("kind"));
        };
    }

    private static UUID uuid(JsonNode message, String field) {
        return UUID.fromString(message.path(field).asString());
    }

    @Override
    public synchronized void start() {
        if (!initialized) {
            dispatcher.initialize();
            container.afterPropertiesSet();
            initialized = true;
        }
        container.start();
        running = true;
    }

    /** May be followed by {@link #start()} again (e.g. paused test contexts); resources stay allocated. */
    @Override
    public synchronized void stop() {
        running = false;
        container.stop();
    }

    @Override
    public void destroy() throws Exception {
        container.destroy();
        dispatcher.shutdown();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
