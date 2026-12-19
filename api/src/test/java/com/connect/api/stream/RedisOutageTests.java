package com.connect.api.stream;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.stream.StreamTestSupport.pending;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestBrowser;
import com.connect.api.support.TestSocket;
import com.connect.core.messaging.MessageService;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.JsonNode;

/**
 * Spec T15: Redis outage and recovery, in its own application context and containers. While Redis is
 * down HTTP fails fast with 503 (sessions live in Redis), durable writes still commit to PostgreSQL and
 * pile up in the outbox; after recovery the same session works again, the outbox drains and connected
 * clients receive what was written during the outage.
 */
@TestPropertySource(properties = {
        "spring.data.redis.timeout=1s",
        "app.stream.relay.max-backoff=1s"
})
class RedisOutageTests extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    @Qualifier("redis")
    GenericContainer<?> redis;

    @Autowired
    MessageService messages;

    @Autowired
    JdbcClient jdbc;

    @Test
    void requestsFailFastDuringAnOutageAndEverythingRecoversAfterwards() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");

            var docker = DockerClientFactory.instance().client();
            docker.pauseContainerCmd(redis.getContainerId()).exec();
            try {
                long started = System.nanoTime();
                TestBrowser.Response down = ana.browser().get("/api/v1/me");
                assertThat(Duration.ofNanos(System.nanoTime() - started)).as("fails fast").isLessThan(Duration.ofSeconds(8));
                assertThat(down.status()).isEqualTo(503);
                assertThat(down.json().get("code").asString()).isEqualTo("service_unavailable");
                assertThat(down.header("Retry-After")).isPresent();

                // A durable write that does not need Redis (as a worker or another entry point would do).
                messages.send(UUID.fromString(ana.userId()), UUID.fromString(channelId), UUID.randomUUID(),
                        "written during the outage");
                await().atMost(TIMEOUT).until(() -> jdbc.sql(
                                "select coalesce(max(attempts), 0) from outbox where channel_id = ?")
                        .param(UUID.fromString(channelId)).query(Long.class).single() > 0);
                assertThat(pending(jdbc, channelId)).as("waiting in the outbox, not lost").isEqualTo(1);
            } finally {
                docker.unpauseContainerCmd(redis.getContainerId()).exec();
            }

            await().atMost(TIMEOUT).until(() -> ana.browser().get("/api/v1/me").status() == 200);
            await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
            JsonNode event = socket.next(StreamTestSupport::isEvent, TIMEOUT).get("event");
            assertThat(event.get("payload").get("body").asString()).isEqualTo("written during the outage");
        }
    }
}
