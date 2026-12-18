package com.connect.stream;

/**
 * A stream consumer. Delivery is at least once and, across channels, unordered: implementations either
 * tolerate duplicates (Redis fan-out; clients dedupe by seq) or deduplicate through a consumer inbox
 * in the same transaction as their side effect.
 */
public interface EventConsumer {

    /** Stable name: the Kafka consumer group is {@code relay-<name>}. */
    String name();

    void accept(StreamedEvent event);

    /**
     * Whether a failing event is retried until it succeeds (blocking its partition) instead of being
     * dead-lettered after a bounded number of attempts.
     */
    default boolean retryForever() {
        return false;
    }
}
