package com.connect.stream;

import com.connect.core.notification.MentionNotifier;
import com.connect.core.shared.event.UserNotice;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates mention notifications (deduplicated by the consumer inbox, see {@link MentionNotifier}) and,
 * after they committed, hints the mentioned users to refetch. A failing notification transaction is
 * retried by the transport; a failing hint is only logged.
 */
public final class MentionNotifications implements EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(MentionNotifications.class);

    private final MentionNotifier notifier;
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public MentionNotifications(MentionNotifier notifier, StringRedisTemplate redis, JsonMapper json) {
        this.notifier = notifier;
        this.redis = redis;
        this.json = json;
    }

    @Override
    public String name() {
        return MentionNotifier.CONSUMER;
    }

    @Override
    public void accept(StreamedEvent event) {
        Set<UUID> notified = notifier.apply(event.event());
        if (notified.isEmpty()) {
            return;
        }
        try {
            redis.convertAndSend(LiveChannels.HINTS, json.writeValueAsString(
                    Map.of("topic", UserNotice.NOTIFICATIONS, "userIds", notified)));
        } catch (RuntimeException failure) {
            log.debug("Dropped notification hint for event {}", event.event().eventId(), failure);
        }
    }
}
