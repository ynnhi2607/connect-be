package com.connect.stream;

import com.connect.core.community.CommunityDirectory;
import com.connect.core.community.DirectMessageService;
import com.connect.core.shared.event.UserNotice;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells clients that a channel they are not looking at has a new message, so unread badges and the
 * conversation list update live:
 *
 * <ul>
 *   <li>direct messages: a {@code dms} hint to the other participants;
 *   <li>server channels: one {@code relay:activity} message; each gateway forwards it to its sockets that
 *       watch that server (membership was checked when they started watching).
 * </ul>
 *
 * Best effort: failures are logged and dropped (never retried, never blocking the stream); clients also
 * refetch unread counts on reconnect.
 */
public final class ActivityHints implements EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ActivityHints.class);

    private final DirectMessageService directMessages;
    private final CommunityDirectory directory;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    /**
     * A channel never moves between servers and a direct message never becomes a server channel, so the
     * answer can be kept: one lookup per channel instead of one per message. Bounded, oldest out first.
     */
    private final Map<UUID, Optional<UUID>> serverOfChannel = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, Optional<UUID>> eldest) {
                    return size() > 10_000;
                }
            });

    public ActivityHints(DirectMessageService directMessages, CommunityDirectory directory, StringRedisTemplate redis,
            JsonMapper json) {
        this.directMessages = directMessages;
        this.directory = directory;
        this.redis = redis;
        this.json = json;
    }

    @Override
    public String name() {
        return "activity-hints";
    }

    @Override
    public void accept(StreamedEvent streamed) {
        if (!"message.created".equals(streamed.event().type())) {
            return;
        }
        UUID channelId = streamed.event().channelId();
        try {
            Optional<UUID> serverId = serverOfChannel.computeIfAbsent(channelId, directory::serverOf);
            if (serverId.isPresent()) {
                redis.convertAndSend(LiveChannels.ACTIVITY, json.writeValueAsString(
                        Map.of("serverId", serverId.get(), "channelId", channelId)));
                return;
            }
            List<UUID> recipients = directMessages.participantsOf(channelId).stream()
                    .filter(user -> !user.equals(streamed.event().actorId()))
                    .toList();
            if (!recipients.isEmpty()) {
                redis.convertAndSend(LiveChannels.HINTS, json.writeValueAsString(
                        Map.of("topic", UserNotice.DIRECT_MESSAGES, "userIds", recipients)));
            }
        } catch (RuntimeException failure) {
            log.debug("Dropped activity hint for event {}", streamed.event().eventId(), failure);
        }
    }
}
