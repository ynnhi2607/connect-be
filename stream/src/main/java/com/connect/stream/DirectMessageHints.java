package com.connect.stream;

import com.connect.core.community.DirectMessageService;
import com.connect.core.shared.event.UserNotice;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells the other participants of a direct message that a new message arrived, so their conversation
 * list reorders even when that conversation is not open. A best-effort hint: failures are logged and
 * dropped (never retried, never blocking the stream), and clients refetch the list on reconnect.
 * Unread counts replace this in phase 4b.
 */
public final class DirectMessageHints implements EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(DirectMessageHints.class);

    private final DirectMessageService directMessages;
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public DirectMessageHints(DirectMessageService directMessages, StringRedisTemplate redis, JsonMapper json) {
        this.directMessages = directMessages;
        this.redis = redis;
        this.json = json;
    }

    @Override
    public String name() {
        return "dm-hints";
    }

    @Override
    public void accept(StreamedEvent streamed) {
        if (!"message.created".equals(streamed.event().type())) {
            return;
        }
        try {
            List<UUID> recipients = directMessages.participantsOf(streamed.event().channelId()).stream()
                    .filter(user -> !user.equals(streamed.event().actorId()))
                    .toList();
            if (!recipients.isEmpty()) {
                redis.convertAndSend(LiveChannels.HINTS, json.writeValueAsString(
                        Map.of("topic", UserNotice.DIRECT_MESSAGES, "userIds", recipients)));
            }
        } catch (RuntimeException failure) {
            log.debug("Dropped direct message hint for event {}", streamed.event().eventId(), failure);
        }
    }
}
