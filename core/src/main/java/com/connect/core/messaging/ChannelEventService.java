package com.connect.core.messaging;

import com.connect.core.community.ChannelSequencer;
import com.connect.core.community.ChannelService;
import com.connect.core.messaging.dto.ChannelEventEnvelope;
import com.connect.core.messaging.dto.EventPage;
import com.connect.core.messaging.repository.ChannelEventRepository;
import com.connect.core.messaging.repository.ChannelEventRepository.StoredEvent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read side of the event log: the authoritative source for catch-up after reconnects and for repairing
 * any live delivery that was lost. Events are immutable and retained for the whole demo, so a range is
 * never silently shortened.
 */
@Service
public class ChannelEventService {

    public static final int MAX_PAGE = 200;
    private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {
    };

    private final ChannelService channels;
    private final ChannelSequencer sequencer;
    private final ChannelEventRepository events;
    private final JsonMapper json;

    public ChannelEventService(ChannelService channels, ChannelSequencer sequencer, ChannelEventRepository events,
            JsonMapper json) {
        this.channels = channels;
        this.sequencer = sequencer;
        this.events = events;
        this.json = json;
    }

    /** The committed head of a channel the caller can read: what clients poll to detect missed events. */
    @Transactional(readOnly = true)
    public long head(UUID actorId, UUID channelId) {
        channels.get(actorId, channelId);
        return sequencer.head(channelId);
    }

    /**
     * Events after {@code after}, up to {@code through} (default and maximum: the current head), at most
     * {@code limit}. Read in one snapshot with the head.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EventPage range(UUID actorId, UUID channelId, long after, Long through, int limit) {
        channels.get(actorId, channelId);
        long head = sequencer.head(channelId);
        long upper = through == null ? head : Math.min(through, head);
        List<StoredEvent> rows = after >= upper ? List.of() : events.findRange(channelId, after, upper, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<ChannelEventEnvelope> page = rows.stream().limit(limit).map(this::envelope).toList();
        String nextAfter = page.isEmpty() ? Long.toString(after) : page.getLast().seq();
        return new EventPage(page, nextAfter, hasMore, Long.toString(head));
    }

    ChannelEventEnvelope envelope(StoredEvent event) {
        return new ChannelEventEnvelope(ChannelEventEnvelope.SCHEMA_VERSION, event.eventId(), event.channelId(),
                Long.toString(event.seq()), event.type(), event.actorId(), event.createdAt(),
                json.readValue(event.payloadJson(), PAYLOAD));
    }
}
