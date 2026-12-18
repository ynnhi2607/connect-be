package com.connect.api.stream;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static com.connect.api.stream.StreamTestSupport.eventId;
import static com.connect.api.stream.StreamTestSupport.inboxRows;
import static com.connect.api.stream.StreamTestSupport.messageCount;
import static com.connect.api.stream.StreamTestSupport.pending;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.connect.api.support.ArmedFaults;
import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestSocket;
import com.connect.core.activity.ActivityProjector;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** The lite profile (production): outbox relay straight to the in-process consumers and Redis fan-out. */
class LiteStreamTests extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ArmedFaults faults;

    @Test
    void theRelayDrainsTheOutboxAndFeedsEveryConsumer() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);

        for (int i = 0; i < 5; i++) {
            send(ana.browser(), channelId, "message " + i).assertStatus(201);
        }

        await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
        await().atMost(TIMEOUT).until(() -> messageCount(jdbc, channelId) == 5);
    }

    /** T08 (lite): the relay dies after the consumers ran but before marking; the retry is absorbed. */
    @Test
    void aRelayCrashAfterPublishingRepublishesWithoutDuplicateSideEffects() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        faults.crashOnceAfterPublish(UUID.fromString(channelId));

        send(ana.browser(), channelId, "published twice").assertStatus(201);

        UUID event = eventId(jdbc, channelId, 1);
        await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
        assertThat(faults.publishCount(event)).as("handed over again after the crash").isEqualTo(2);
        assertThat(faults.consumeCount(ActivityProjector.CONSUMER, event)).isEqualTo(2);
        assertThat(inboxRows(jdbc, ActivityProjector.CONSUMER, event)).isEqualTo(1);
        assertThat(messageCount(jdbc, channelId)).as("counted once despite two deliveries").isEqualTo(1);
    }

    /**
     * T12: Pub/Sub loses the final event of a channel while the client is connected. No later event will
     * reveal the gap, so the client's periodic head poll must: the head moves past the cursor and the
     * events API returns exactly the missing event.
     */
    @Test
    void aLostFinalLiveEventIsRepairedFromTheHeadAndTheLog() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");
            send(ana.browser(), channelId, "delivered").assertStatus(201);
            assertThat(socket.next("event").get("event").get("seq").asString()).isEqualTo("1");

            faults.dropLive(UUID.fromString(channelId));
            try {
                send(ana.browser(), channelId, "lost in pub/sub").assertStatus(201);
                await().atMost(TIMEOUT).until(() -> pending(jdbc, channelId) == 0);
                assertThat(socket.drain(Duration.ofMillis(700))).noneMatch(StreamTestSupport::isEvent);
            } finally {
                faults.restoreLive(UUID.fromString(channelId));
            }

            String head = ana.browser().get("/api/v1/channels/" + channelId + "/head").assertStatus(200)
                    .json().get("head").asString();
            assertThat(head).as("the head reveals the gap").isEqualTo("2");
            JsonNode repair = ana.browser().get("/api/v1/channels/" + channelId + "/events?after=1&through=2")
                    .assertStatus(200).json();
            assertThat(repair.get("events")).hasSize(1);
            assertThat(repair.get("events").get(0).get("payload").get("body").asString())
                    .isEqualTo("lost in pub/sub");
        }
    }

    @Test
    void liveFramesCarryTheSameEnvelopeAsTheLog() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");
            send(ana.browser(), channelId, "same shape").assertStatus(201);

            JsonNode live = socket.next(StreamTestSupport::isEvent, TIMEOUT).get("event");
            JsonNode logged = ana.browser().get("/api/v1/channels/" + channelId + "/events?after=0")
                    .assertStatus(200).json().get("events").get(0);
            assertThat(live).isEqualTo(logged);
        }
    }
}
