package com.connect.api.support;

import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * The full profile: outbox relay to Kafka, one consumer group per stream consumer, Redis fan-out.
 * Its own application context with its own containers. Producer timeouts are short so broker outages
 * surface within seconds.
 */
@Import({TestcontainersConfiguration.class, KafkaContainerConfiguration.class})
@TestPropertySource(properties = {
        "app.stream.transport=kafka",
        "app.stream.relay.max-backoff=1s",
        "spring.kafka.producer.properties.request.timeout.ms=2000",
        "spring.kafka.producer.properties.delivery.timeout.ms=4000",
        "spring.kafka.producer.properties.max.block.ms=2000"
})
public abstract class FullStackTest extends IntegrationTest {
}
