package com.connect.stream;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Lite profile: no broker. The relay runs every consumer in-process, in outbox order, and an event
 * counts as published only when all consumers succeeded; otherwise the relay retries it, and consumers
 * see a duplicate, exactly as with a broker redelivery. Suits a single node; with several gateway nodes
 * fan-out still works because it goes through Redis.
 */
public final class DirectTransport implements EventTransport {

    private final List<EventConsumer> consumers;
    private final StreamFaults faults;

    public DirectTransport(List<EventConsumer> consumers, StreamFaults faults) {
        this.consumers = List.copyOf(consumers);
        this.faults = faults;
    }

    @Override
    public CompletableFuture<?> send(StreamedEvent event) {
        try {
            for (EventConsumer consumer : consumers) {
                consumer.accept(event);
                faults.afterConsume(consumer.name(), event.event());
            }
            return CompletableFuture.completedFuture(null);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
