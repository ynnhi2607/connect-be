package com.connect.api.realtime;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RealtimeGatewayTests extends IntegrationTest {

    private static final Duration QUIET = Duration.ofMillis(700);

    private static boolean isEvent(JsonNode frame) {
        return "event".equals(frame.path("type").asString());
    }

    private static long seq(JsonNode eventFrame) {
        return Long.parseLong(eventFrame.get("event").get("seq").asString());
    }

    private String join(Session owner, Session joiner, String channelId) {
        String serverId = owner.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
        return serverId;
    }

    @Test
    void subscribersReceiveCommittedEventsLive() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            JsonNode subscribed = socket.next("subscribed");
            assertThat(subscribed.get("channelId").asString()).isEqualTo(channelId);
            assertThat(subscribed.get("head").asString()).isEqualTo("0");

            send(ana.browser(), channelId, "hello realtime").assertStatus(201);

            JsonNode event = socket.next("event").get("event");
            assertThat(event.get("schemaVersion").asInt()).isEqualTo(1);
            assertThat(event.get("type").asString()).isEqualTo("message.created");
            assertThat(event.get("seq").asString()).isEqualTo("1");
            assertThat(event.get("actorId").asString()).isEqualTo(ana.userId());
            assertThat(event.get("payload").get("body").asString()).isEqualTo("hello realtime");
            assertThat(event.get("payload").get("authorName").asString()).isEqualTo("Ana");
        }
    }

    @Test
    void pingIsAnswered() {
        Session ana = signUp("Ana");
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.send(Map.of("type", "ping"));
            assertThat(socket.next("pong")).isNotNull();
        }
    }

    @Test
    void theHandshakeNeedsASessionAndAnAllowedOrigin() {
        Session ana = signUp("Ana");

        assertThatThrownBy(() -> TestSocket.connect(browser()))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(e -> assertThat(((WebSocketHandshakeException) e.getCause()).getResponse().statusCode())
                        .isEqualTo(401));
        assertThatThrownBy(() -> TestSocket.connect(ana.browser(), "https://evil.example"))
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(e -> assertThat(((WebSocketHandshakeException) e.getCause()).getResponse().statusCode())
                        .isEqualTo(403));
    }

    @Test
    void outsidersCannotSubscribeAndReceiveNothing() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session eve = signUp("Eve");
        try (TestSocket socket = TestSocket.connect(eve.browser())) {
            socket.subscribe(channelId);

            JsonNode error = socket.next("error");
            assertThat(error.get("code").asString()).isEqualTo("channel_not_found");

            send(ana.browser(), channelId, "private").assertStatus(201);
            assertThat(socket.drain(QUIET)).noneMatch(RealtimeGatewayTests::isEvent);
        }
    }

    /** T11: disconnect, miss events, reconnect: subscribe gives the head, catch-up fills the gap exactly. */
    @Test
    void reconnectingClientsCatchUpContiguously() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        long cursor;
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");
            send(ana.browser(), channelId, "one").assertStatus(201);
            send(ana.browser(), channelId, "two").assertStatus(201);
            socket.next(RealtimeGatewayTests::isEvent, Duration.ofSeconds(10));
            cursor = seq(socket.next(RealtimeGatewayTests::isEvent, Duration.ofSeconds(10)));
        }
        for (int i = 3; i <= 7; i++) {
            send(ana.browser(), channelId, "missed " + i).assertStatus(201);
        }

        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            long head = Long.parseLong(socket.next("subscribed").get("head").asString());
            JsonNode page = ana.browser().get("/api/v1/channels/" + channelId + "/events?after=" + cursor
                    + "&through=" + head).assertStatus(200).json();

            assertThat(head).isEqualTo(7);
            assertThat(page.get("events").valueStream().map(e -> Long.parseLong(e.get("seq").asString())))
                    .containsExactly(3L, 4L, 5L, 6L, 7L);
            assertThat(page.get("events").get(0).get("payload").get("body").asString()).isEqualTo("missed 3");
            assertThat(page.get("hasMore").asBoolean()).isFalse();
            assertThat(page.get("nextAfter").asString()).isEqualTo("7");
        }
    }

    @Test
    void catchUpIsPagedAndCappedAtTheHead() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        for (int i = 0; i < 5; i++) {
            send(ana.browser(), channelId, "m" + i).assertStatus(201);
        }
        String events = "/api/v1/channels/" + channelId + "/events";

        JsonNode first = ana.browser().get(events + "?after=0&limit=2").json();
        assertThat(first.get("hasMore").asBoolean()).isTrue();
        assertThat(first.get("nextAfter").asString()).isEqualTo("2");
        JsonNode beyond = ana.browser().get(events + "?after=4&through=999").json();
        assertThat(beyond.get("events")).hasSize(1);
        assertThat(ana.browser().get("/api/v1/channels/" + channelId + "/head").json().get("head").asString())
                .isEqualTo("5");
        signUp("Eve").browser().get(events).assertStatus(404);
    }

    /**
     * T17: the subscribe/snapshot race. A client reads history (head h0), then subscribes while another
     * user keeps writing. Live events after "subscribed" plus catch-up of (h0, head] must cover every
     * sequence after h0 with no gap.
     */
    @Test
    void subscribingDuringWritesLeavesNoGap() throws Exception {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session bob = signUp("Bob");
        join(ana, bob, channelId);
        int total = 40;
        for (int i = 0; i < 5; i++) {
            send(ana.browser(), channelId, "before " + i).assertStatus(201);
        }
        long snapshotHead = Long.parseLong(bob.browser().get("/api/v1/channels/" + channelId + "/messages")
                .json().get("head").asString());

        try (var writer = Executors.newVirtualThreadPerTaskExecutor();
                TestSocket socket = TestSocket.connect(bob.browser())) {
            var writing = writer.submit(() -> {
                for (int i = 5; i < total; i++) {
                    send(ana.browser(), channelId, "during " + i).assertStatus(201);
                }
            });
            Thread.sleep(50);
            socket.subscribe(channelId);
            long head = Long.parseLong(socket.next("subscribed").get("head").asString());
            writing.get();

            var seen = new TreeSet<Long>();
            List<JsonNode> catchUp = new ArrayList<>();
            bob.browser().get("/api/v1/channels/" + channelId + "/events?after=" + snapshotHead + "&through=" + head)
                    .json().get("events").forEach(catchUp::add);
            catchUp.forEach(e -> seen.add(Long.parseLong(e.get("seq").asString())));
            while (seen.isEmpty() || seen.last() < total) {
                seen.add(seq(socket.next(RealtimeGatewayTests::isEvent, Duration.ofSeconds(10))));
            }

            assertThat(seen).containsExactlyElementsOf(
                    LongStream.rangeClosed(snapshotHead + 1, total).boxed().toList());
        }
    }

    @Test
    void removedMembersAreUnsubscribedImmediately() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        Session bob = signUp("Bob");
        String serverId = join(ana, bob, channelId);
        try (TestSocket socket = TestSocket.connect(bob.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");

            ana.browser().delete("/api/v1/servers/" + serverId + "/members/" + bob.userId()).assertStatus(204);

            JsonNode unsubscribed = socket.next("unsubscribed");
            assertThat(unsubscribed.get("channelId").asString()).isEqualTo(channelId);
            assertThat(unsubscribed.get("reason").asString()).isEqualTo("access_revoked");
            send(ana.browser(), channelId, "after removal").assertStatus(201);
            assertThat(socket.drain(QUIET)).noneMatch(RealtimeGatewayTests::isEvent);
        }
    }

    @Test
    void deletingAChannelEndsItsSubscriptions() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String serverId = ana.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        ana.browser().post("/api/v1/servers/" + serverId + "/channels", Map.of("name", "keep")).assertStatus(201);
        try (TestSocket socket = TestSocket.connect(ana.browser())) {
            socket.subscribe(channelId);
            socket.next("subscribed");

            ana.browser().delete("/api/v1/channels/" + channelId).assertStatus(204);

            assertThat(socket.next("unsubscribed").get("reason").asString()).isEqualTo("channel_deleted");
        }
    }

    @Test
    void loggingOutClosesTheSocket() {
        Session ana = signUp("Ana");
        TestSocket socket = TestSocket.connect(ana.browser());

        ana.browser().post("/api/v1/auth/logout", null).assertStatus(204);

        assertThat(socket.awaitClose(Duration.ofSeconds(10))).isEqualTo(4001);
    }
}
