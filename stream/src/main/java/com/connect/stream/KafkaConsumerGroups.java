package com.connect.stream;

import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

/**
 * One Kafka consumer group per {@link EventConsumer} ({@code relay-<name>}), so every consumer sees every
 * event exactly as often as Kafka delivers it, independent of how many nodes run. (Putting the gateways
 * in one group would split the events between them instead of broadcasting.)
 *
 * <p>Offsets are committed per record after the consumer returned (ack mode RECORD), i.e. after its side
 * effect committed. A crash in between redelivers the record; consumers deduplicate. Failures are retried
 * in place, which keeps the partition's order: forever for the live fan-out (skipping would silently lose
 * live delivery for everyone), a bounded number of times for projections, which then go to the
 * dead-letter topic for an explicit replay.
 */
public final class KafkaConsumerGroups implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerGroups.class);

    private final List<ConcurrentMessageListenerContainer<String, String>> containers = new ArrayList<>();
    private volatile boolean running;

    public KafkaConsumerGroups(ConsumerFactory<String, String> consumerFactory, KafkaTemplate<String, String> kafka,
            List<EventConsumer> consumers, EventCodec codec, StreamFaults faults, StreamProperties properties) {
        for (EventConsumer consumer : consumers) {
            String group = "relay-" + consumer.name();
            var containerProperties = new ContainerProperties(properties.topic());
            containerProperties.setGroupId(group);
            containerProperties.setClientId(group);
            containerProperties.setAckMode(ContainerProperties.AckMode.RECORD);
            containerProperties.setMessageListener((MessageListener<String, String>) record ->
                    handle(consumer, record, codec, faults));
            var container = new ConcurrentMessageListenerContainer<>(consumerFactory, containerProperties);
            container.setConcurrency(properties.consumers().concurrency());
            container.setCommonErrorHandler(errorHandler(consumer, kafka, properties));
            container.setBeanName(group);
            containers.add(container);
        }
    }

    private static void handle(EventConsumer consumer, ConsumerRecord<String, String> record, EventCodec codec,
            StreamFaults faults) {
        StreamedEvent event;
        try {
            event = codec.decode(record.value());
        } catch (JacksonException unreadable) {
            // Retrying cannot fix it and it must not block the partition; clients repair from the log.
            log.error("Skipping unreadable record {}-{}@{}", record.topic(), record.partition(), record.offset(),
                    unreadable);
            return;
        }
        consumer.accept(event);
        faults.afterConsume(consumer.name(), event.event());
    }

    private static CommonErrorHandler errorHandler(EventConsumer consumer, KafkaTemplate<String, String> kafka,
            StreamProperties properties) {
        if (consumer.retryForever()) {
            var backOff = new ExponentialBackOff(200, 2.0);
            backOff.setMaxInterval(5_000);
            return new DefaultErrorHandler(backOff);
        }
        var backOff = new ExponentialBackOffWithMaxRetries(6);
        backOff.setInitialInterval(200);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(5_000);
        var deadLetter = new DeadLetterPublishingRecoverer(kafka,
                (record, failure) -> new TopicPartition(properties.deadLetterTopic(), record.partition()));
        return new DefaultErrorHandler(deadLetter, backOff);
    }

    @Override
    public void start() {
        containers.forEach(ConcurrentMessageListenerContainer::start);
        running = true;
    }

    @Override
    public void stop() {
        containers.forEach(ConcurrentMessageListenerContainer::stop);
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
