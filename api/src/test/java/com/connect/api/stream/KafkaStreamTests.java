package com.connect.api.stream;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static com.connect.api.stream.StreamTestSupport.distinctSeqs;
import static com.connect.api.stream.StreamTestSupport.eventId;
import static com.connect.api.stream.StreamTestSupport.inboxRows;
import static com.connect.api.stream.StreamTestSupport.maxAttempts;
import static com.connect.api.stream.StreamTestSupport.messageCount;
import static com.connect.api.stream.StreamTestSupport.pending;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.connect.api.support.ArmedFaults;
import com.connect.api.support.FullStackTest;
import com.connect.api.support.SecondNode;
import com.connect.api.support.TestSocket;
import com.connect.core.activity.ActivityProjector;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/** Spec T07-T10 on the full profile: outbox relay, a real Kafka broker, consumer groups, Redis fan-out. */
// T10 starts a second node, whose relay and consumers would then share the work (and the fault counters
// only see this node), so it runs last.
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KafkaStreamTests extends FullStackTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static SecondNode nodeB;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ArmedFaults faults;

    @Autowired
    KafkaContainer kafka;

    @Autowired
    PostgreSQLContainer postgres;

    @Autowired
    @Qualifier("redis")
    GenericContainer<?> redis;

    @AfterAll
    static void stopSecondNode() {
        if (nodeB != null) {
            nodeB.close();
            nodeB = null;
        }
    }

    /**
     * T07: with the broker down, sends still commit (the outbox is the durable hand-off), the outbox
     * accumulates and the relay records failed attempts. After recovery it drains in order and a
     * connected client receives every event in sequence.
     */
    @Test
    void sendsSurviveABrokerOutageAndDrainInOrderAfterRecovery() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        int messages = 20;
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");

            var docker = DockerClientFactory.instance().client();
            docker.pauseContainerCmd(kafka.getContainerId()).exec();
            try {
                for (int i = 1; i <= messages; i++) {
                    send(ana.browser(), channelId, "during outage " + i).assertStatus(201);
                }
                assertThat(pending(jdbc, channelId)).as("all accepted, none published yet").isEqualTo(messages);
                await().atMost(TIMEOUT).until(() -> maxAttempts(jdbc, channelId) > 0);
            } finally {
                docker.unpauseContainerCmd(kafka.getContainerId()).exec();
            }

            await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
            assertThat(distinctSeqs(socket, messages, TIMEOUT))
                    .containsExactlyElementsOf(LongStream.rangeClosed(1, messages).boxed().toList());
        }
    }

    /**
     * T08: the relay dies after Kafka acknowledged an event but before marking it published. The next
     * leader publishes it again, so Kafka holds it twice; the projection still counts it once (inbox).
     */
    @Test
    void aRelayCrashAfterTheBrokerAckDuplicatesTransportButNotSideEffects() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        faults.crashOnceAfterPublish(UUID.fromString(channelId));

        send(ana.browser(), channelId, "acked, then crashed").assertStatus(201);

        UUID event = eventId(jdbc, channelId, 1);
        await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
        assertThat(faults.publishCount(event)).as("published to Kafka twice").isEqualTo(2);
        await().atMost(TIMEOUT).until(() -> faults.consumeCount(ActivityProjector.CONSUMER, event) == 2);
        assertThat(inboxRows(jdbc, ActivityProjector.CONSUMER, event)).isEqualTo(1);
        assertThat(messageCount(jdbc, channelId)).as("the duplicate changed nothing").isEqualTo(1);
    }

    /**
     * T09: a consumer commits its side effect and dies before the offset commit. Kafka redelivers the
     * record; the inbox row from the first attempt turns the redelivery into a no-op.
     */
    @Test
    void aConsumerCrashBeforeTheOffsetCommitIsReplayedWithoutASecondEffect() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        faults.crashOnceAfterConsume(ActivityProjector.CONSUMER, UUID.fromString(channelId));

        send(ana.browser(), channelId, "consumed, then crashed").assertStatus(201);

        UUID event = eventId(jdbc, channelId, 1);
        await().atMost(TIMEOUT).until(() -> faults.consumeCount(ActivityProjector.CONSUMER, event) >= 2);
        assertThat(inboxRows(jdbc, ActivityProjector.CONSUMER, event)).isEqualTo(1);
        assertThat(messageCount(jdbc, channelId)).as("the redelivery changed nothing").isEqualTo(1);
    }

    /**
     * T10: two gateway nodes, one subscriber on each. Both receive the event, whichever node committed
     * it: fan-out goes through one consumer group and Redis, not through a shared group of gateways
     * (which would hand each event to only one of them).
     */
    @Test
    @Order(Integer.MAX_VALUE)
    void subscribersOnDifferentNodesBothReceiveTheEvent() {
        if (nodeB == null) {
            nodeB = SecondNode.start(postgres, redis,
                    "--app.stream.transport=kafka",
                    "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers());
        }
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = generalChannel(ana);
        String serverId = ana.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = ana.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        bob.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);

        try (TestSocket onA = TestSocket.connect(ana.browser());
                TestSocket onB = TestSocket.connect(bob.browser().on(nodeB.baseUrl()))) {
            onA.subscribe(channelId);
            onA.next("subscribed");
            onB.subscribe(channelId);
            onB.next("subscribed");

            send(bob.browser().on(nodeB.baseUrl()), channelId, "hello both nodes").assertStatus(201);

            for (TestSocket socket : List.of(onA, onB)) {
                JsonNode event = socket.next(StreamTestSupport::isEvent, TIMEOUT).get("event");
                assertThat(event.get("payload").get("body").asString()).isEqualTo("hello both nodes");
            }
        }
    }
}
