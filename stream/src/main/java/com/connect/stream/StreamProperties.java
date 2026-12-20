package com.connect.stream;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Event streaming settings. {@code transport} selects the deployment profile:
 *
 * <ul>
 *   <li>{@code redis} (lite, production on a 1 GB VM): the relay hands each event straight to the local
 *       consumers (Redis fan-out, projections). Same outbox, inbox and client guarantees, no broker.
 *   <li>{@code kafka} (full, local and CI): the relay publishes to Kafka, keyed by channel id; every
 *       consumer is its own consumer group.
 * </ul>
 *
 * Roles: {@code relay.enabled} and {@code consumers.enabled} let the same image run as gateway-only
 * nodes and a worker. Enabling the relay on several nodes is safe: one holds the leadership lock.
 */
@ConfigurationProperties("app.stream")
public record StreamProperties(
        @DefaultValue("redis") Transport transport,
        @DefaultValue("relay.channel-events.v1") String topic,
        @DefaultValue("6") int partitions,
        @DefaultValue("1") short replicas,
        @DefaultValue Relay relay,
        @DefaultValue Consumers consumers) {

    public enum Transport { REDIS, KAFKA }

    /**
     * @param idlePoll    longest wait between scans when no NOTIFY arrives (safety net)
     * @param standbyPoll how often a non-leader retries to take over
     * @param sendTimeout upper bound for one broker acknowledgement
     * @param retention   published outbox rows are purged after this long
     */
    public record Relay(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("200") int batchSize,
            @DefaultValue("1s") Duration idlePoll,
            @DefaultValue("2s") Duration standbyPoll,
            @DefaultValue("100ms") Duration initialBackoff,
            @DefaultValue("5s") Duration maxBackoff,
            @DefaultValue("60s") Duration sendTimeout,
            @DefaultValue("1d") Duration retention) {
    }

    public record Consumers(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("3") int concurrency) {
    }

    public String deadLetterTopic() {
        return topic + ".dlt";
    }
}
