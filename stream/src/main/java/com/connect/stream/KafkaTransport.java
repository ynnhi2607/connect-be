package com.connect.stream;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Full profile: one record per event on {@code relay.channel-events.v1}, keyed by channel id so a
 * channel's events share a partition and keep their order. The producer is idempotent with
 * {@code acks=all}; that removes duplicates from producer retries, not from a relay that republishes
 * after a crash, which consumers handle.
 */
public final class KafkaTransport implements EventTransport {

    static final String EVENT_ID_HEADER = "event-id";

    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public KafkaTransport(KafkaTemplate<String, String> kafka, String topic) {
        this.kafka = kafka;
        this.topic = topic;
    }

    @Override
    public CompletableFuture<?> send(StreamedEvent event) {
        var record = new ProducerRecord<>(topic, event.event().channelId().toString(), event.json());
        record.headers().add(EVENT_ID_HEADER, event.event().eventId().toString().getBytes(StandardCharsets.UTF_8));
        try {
            return kafka.send(record);
        } catch (RuntimeException failure) {
            // e.g. metadata unavailable within max.block.ms while the broker is down
            return CompletableFuture.failedFuture(failure);
        }
    }
}
