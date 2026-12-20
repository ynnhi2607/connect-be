package com.connect.core.messaging;

import com.connect.core.messaging.dto.PendingEvent;
import com.connect.core.messaging.repository.OutboxRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Relay-facing side of the transactional outbox. Rows are written by {@link ChannelCommands} in the
 * same transaction as their event; this service only reads and marks them. Each call is its own short
 * statement: the relay never holds a transaction open while waiting for a broker.
 */
@Service
public class Outbox {

    private final OutboxRepository outbox;
    private final ChannelEventService events;
    private final Clock clock;

    public Outbox(OutboxRepository outbox, ChannelEventService events, Clock clock) {
        this.outbox = outbox;
        this.events = events;
        this.clock = clock;
    }

    /** Oldest pending rows first. Never skips a row: a failing head blocks those behind it. */
    public List<PendingEvent> pending(int limit) {
        return outbox.pending(limit).stream()
                .map(row -> new PendingEvent(row.id(), events.envelope(row.event())))
                .toList();
    }

    public void markPublished(Collection<Long> outboxIds) {
        outbox.markPublished(outboxIds, clock.instant());
    }

    public void recordFailure(long outboxId, String error, Instant nextAttemptAt) {
        outbox.recordFailure(outboxId, error, nextAttemptAt);
    }

    public long pendingCount() {
        return outbox.pendingCount();
    }

    public int purgePublishedBefore(Instant cutoff) {
        return outbox.deletePublishedBefore(cutoff);
    }
}
