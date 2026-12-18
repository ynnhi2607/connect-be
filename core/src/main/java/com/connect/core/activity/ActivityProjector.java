package com.connect.core.activity;

import com.connect.core.activity.repository.ActivityRepository;
import com.connect.core.messaging.dto.ChannelEventEnvelope;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stream consumer that maintains {@code channel_activity} (message count, last activity) from channel
 * events. Delivery is at least once (relay retries, consumer restarts before an offset commit), so the
 * inbox row and the projection update commit in one transaction: a redelivered event finds its inbox
 * row and changes nothing. The update itself is order-independent (sums and maxima), so events of
 * different channels or partitions may arrive in any order.
 */
@Service
public class ActivityProjector {

    /** Inbox name of this consumer; one inbox namespace per consumer. */
    public static final String CONSUMER = "activity";

    private final ActivityRepository activity;
    private final Clock clock;

    public ActivityProjector(ActivityRepository activity, Clock clock) {
        this.activity = activity;
        this.clock = clock;
    }

    /** @return false when the event had already been processed (duplicate delivery) */
    @Transactional
    public boolean apply(ChannelEventEnvelope event) {
        if (!activity.recordInInbox(CONSUMER, event.eventId(), clock.instant())) {
            return false;
        }
        long seq = Long.parseLong(event.seq());
        switch (event.type()) {
            case "message.created" -> activity.add(event.channelId(), 1, event.occurredAt(), seq);
            case "message.deleted" -> activity.add(event.channelId(), -1, null, seq);
            default -> activity.add(event.channelId(), 0, null, seq);
        }
        return true;
    }

    public long messageCount(UUID channelId) {
        return activity.messageCount(channelId);
    }
}
