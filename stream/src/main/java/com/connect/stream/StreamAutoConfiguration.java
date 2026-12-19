package com.connect.stream;

import com.connect.core.activity.ActivityProjector;
import com.connect.core.community.CommunityDirectory;
import com.connect.core.community.DirectMessageService;
import com.connect.core.notification.MentionNotifier;
import com.connect.core.messaging.Outbox;
import java.time.Clock;
import java.util.List;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the stream for the selected transport and roles. An auto-configuration (not component scanned)
 * so that a test or fault-lab {@link StreamFaults} bean takes precedence over the no-op default.
 */
@AutoConfiguration
@EnableConfigurationProperties(StreamProperties.class)
public class StreamAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    StreamFaults streamFaults() {
        return StreamFaults.NONE;
    }

    @Bean
    EventCodec eventCodec(JsonMapper json) {
        return new EventCodec(json);
    }

    @Bean
    LiveFanout liveFanout(StringRedisTemplate redis, StreamFaults faults) {
        return new LiveFanout(redis, faults);
    }

    @Bean
    ActivityConsumer activityConsumer(ActivityProjector projector) {
        return new ActivityConsumer(projector);
    }

    @Bean
    ActivityHints activityHints(DirectMessageService directMessages, CommunityDirectory directory,
            StringRedisTemplate redis, JsonMapper json) {
        return new ActivityHints(directMessages, directory, redis, json);
    }

    @Bean
    MentionNotifications mentionNotifications(MentionNotifier notifier, StringRedisTemplate redis, JsonMapper json) {
        return new MentionNotifications(notifier, redis, json);
    }

    @Bean
    @ConditionalOnBooleanProperty(name = "app.stream.relay.enabled", matchIfMissing = true)
    OutboxRelay outboxRelay(DataSource dataSource, Outbox outbox, EventTransport transport, EventCodec codec,
            StreamFaults faults, StreamProperties properties, Clock clock) {
        return new OutboxRelay(dataSource, outbox, transport, codec, faults, properties.relay(), clock);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "app.stream.transport", havingValue = "redis", matchIfMissing = true)
    static class Lite {

        @Bean
        EventTransport directTransport(List<EventConsumer> consumers, StreamFaults faults) {
            return new DirectTransport(consumers, faults);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "app.stream.transport", havingValue = "kafka")
    static class Full {

        @Bean
        NewTopic channelEventsTopic(StreamProperties properties) {
            return TopicBuilder.name(properties.topic())
                    .partitions(properties.partitions())
                    .replicas(properties.replicas())
                    .build();
        }

        @Bean
        NewTopic channelEventsDeadLetterTopic(StreamProperties properties) {
            return TopicBuilder.name(properties.deadLetterTopic())
                    .partitions(properties.partitions())
                    .replicas(properties.replicas())
                    .build();
        }

        @Bean
        EventTransport kafkaTransport(KafkaTemplate<String, String> kafka, StreamProperties properties) {
            return new KafkaTransport(kafka, properties.topic());
        }

        @Bean
        @ConditionalOnBooleanProperty(name = "app.stream.consumers.enabled", matchIfMissing = true)
        KafkaConsumerGroups kafkaConsumerGroups(ConsumerFactory<String, String> consumerFactory,
                KafkaTemplate<String, String> kafka, List<EventConsumer> consumers, EventCodec codec,
                StreamFaults faults, StreamProperties properties) {
            return new KafkaConsumerGroups(consumerFactory, kafka, consumers, codec, faults, properties);
        }
    }
}
