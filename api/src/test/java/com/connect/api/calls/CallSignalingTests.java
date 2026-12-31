package com.connect.api.calls;

import static com.connect.api.social.SocialTestSupport.befriend;
import static com.connect.api.social.SocialTestSupport.setRelationship;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.SecondNode;
import com.connect.api.support.TestSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * One-to-one call signalling over the gateway. Phase 5a exit gate: calls connect through the relay,
 * blocked users cannot call. Media itself is peer to peer and not part of these tests.
 */
class CallSignalingTests extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration QUIET = Duration.ofMillis(700);
    private static SecondNode nodeB;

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

    private static boolean is(JsonNode frame, String type) {
        return type.equals(frame.path("type").asString());
    }

    private static JsonNode next(TestSocket socket, String type) {
        return socket.next(frame -> is(frame, type), TIMEOUT);
    }

    private static String dm(Session a, Session b) {
        befriend(a, b);
        return a.browser().post("/api/v1/dms", Map.of("userId", b.userId())).json().get("id").asString();
    }

    private static void start(TestSocket socket, String channelId) {
        socket.send(Map.of("type", "call.start", "channelId", channelId));
    }

    private static void send(TestSocket socket, String type, String callId) {
        socket.send(Map.of("type", type, "callId", callId));
    }

    @Test
    void aCallRingsEveryTabTheFirstAnswerWinsAndSignalsFlowBetweenTheTwoSockets() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);

        try (TestSocket caller = TestSocket.connect(ana.browser());
                TestSocket bobLaptop = TestSocket.connect(bob.browser());
                TestSocket bobPhone = TestSocket.connect(bob.browser())) {
            start(caller, channelId);
            JsonNode ringing = next(caller, "call.ringing");
            String callId = ringing.get("callId").asString();
            assertThat(ringing.get("peer").get("displayName").asString()).isEqualTo("Bob");
            assertThat(next(bobLaptop, "call.incoming").get("from").get("displayName").asString()).isEqualTo("Ana");
            assertThat(next(bobPhone, "call.incoming").get("callId").asString()).isEqualTo(callId);

            send(bobLaptop, "call.accept", callId);
            assertThat(next(caller, "call.accepted").get("callId").asString()).isEqualTo(callId);
            next(bobLaptop, "call.accepted");
            assertThat(next(bobPhone, "call.ended").get("reason").asString()).isEqualTo("answered_elsewhere");

            caller.send(Map.of("type", "call.signal", "callId", callId,
                    "payload", Map.of("sdp", Map.of("type", "offer", "sdp", "v=0 offer"))));
            JsonNode offer = next(bobLaptop, "call.signal");
            assertThat(offer.get("payload").get("sdp").get("type").asString()).isEqualTo("offer");
            assertThat(bobPhone.drain(QUIET)).as("only the answering socket").noneMatch(f -> is(f, "call.signal"));

            bobLaptop.send(Map.of("type", "call.signal", "callId", callId,
                    "payload", Map.of("candidate", Map.of("candidate", "candidate:1 1 udp 1 10.0.0.1 5000 typ host"))));
            assertThat(next(caller, "call.signal").get("payload").has("candidate")).isTrue();

            send(caller, "call.hangup", callId);
            assertThat(next(caller, "call.ended").get("reason").asString()).isEqualTo("hangup");
            assertThat(next(bobLaptop, "call.ended").get("reason").asString()).isEqualTo("hangup");

            start(caller, channelId);
            assertThat(next(caller, "call.ringing").get("callId").asString()).as("not busy any more").isNotEqualTo(callId);
        }
    }

    @Test
    void blockedPeopleCannotCallEachOther() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);
        setRelationship(bob, ana, "BLOCKED").assertStatus(200);

        try (TestSocket ana1 = TestSocket.connect(ana.browser()); TestSocket bob1 = TestSocket.connect(bob.browser())) {
            start(ana1, channelId);
            assertThat(next(ana1, "error").get("code").asString()).isEqualTo("dm_blocked");
            start(bob1, channelId);
            assertThat(next(bob1, "error").get("code").asString()).as("both directions").isEqualTo("dm_blocked");
            assertThat(bob1.drain(QUIET)).noneMatch(f -> is(f, "call.incoming"));
        }
    }

    @Test
    void onlyOneToOneConversationsCanBeCalledByTheirParticipants() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session cat = signUp("Cat");
        Session eve = signUp("Eve");
        String channelId = dm(ana, bob);
        befriend(ana, cat);
        String groupId = ana.browser().post("/api/v1/dms/groups", Map.of("userIds", List.of(bob.userId(), cat.userId())))
                .assertStatus(201).json().get("id").asString();

        try (TestSocket anaSocket = TestSocket.connect(ana.browser()); TestSocket eveSocket = TestSocket.connect(eve.browser())) {
            start(anaSocket, groupId);
            assertThat(next(anaSocket, "error").get("code").asString()).isEqualTo("not_a_direct_conversation");
            start(eveSocket, channelId);
            assertThat(next(eveSocket, "error").get("code").asString()).isEqualTo("channel_not_found");
        }
    }

    @Test
    void someoneAlreadyRingingIsBusyAndOutsidersCannotSignal() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        Session cat = signUp("Cat");
        Session eve = signUp("Eve");
        String anaBob = dm(ana, bob);
        String catBob = dm(cat, bob);

        try (TestSocket anaSocket = TestSocket.connect(ana.browser());
                TestSocket bobSocket = TestSocket.connect(bob.browser());
                TestSocket catSocket = TestSocket.connect(cat.browser());
                TestSocket eveSocket = TestSocket.connect(eve.browser())) {
            start(anaSocket, anaBob);
            String callId = next(anaSocket, "call.ringing").get("callId").asString();
            next(bobSocket, "call.incoming");

            start(catSocket, catBob);
            assertThat(next(catSocket, "call.ended").get("reason").asString()).isEqualTo("busy");

            eveSocket.send(Map.of("type", "call.signal", "callId", callId, "payload", Map.of("sdp", Map.of())));
            assertThat(next(eveSocket, "error").get("code").asString()).isEqualTo("call_not_found");
            send(eveSocket, "call.accept", callId);
            assertThat(next(eveSocket, "error").get("code").asString()).isEqualTo("call_not_found");
        }
    }

    @Test
    void anUnansweredCallTimesOutAndADeclinedOneEndsForBoth() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);
        try (TestSocket anaSocket = TestSocket.connect(ana.browser()); TestSocket bobSocket = TestSocket.connect(bob.browser())) {
            start(anaSocket, channelId);
            next(bobSocket, "call.incoming");
            assertThat(next(anaSocket, "call.ended").get("reason").asString()).as("ring timeout 3 s in tests")
                    .isEqualTo("timeout");
            assertThat(next(bobSocket, "call.ended").get("reason").asString()).isEqualTo("timeout");

            start(anaSocket, channelId);
            String callId = next(bobSocket, "call.incoming").get("callId").asString();
            send(bobSocket, "call.decline", callId);
            assertThat(next(anaSocket, "call.ended").get("reason").asString()).isEqualTo("declined");
        }
    }

    @Test
    void everyEndedCallLeavesASummaryInTheConversation() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);
        try (TestSocket anaSocket = TestSocket.connect(ana.browser()); TestSocket bobSocket = TestSocket.connect(bob.browser())) {
            start(anaSocket, channelId);
            String declined = next(bobSocket, "call.incoming").get("callId").asString();
            send(bobSocket, "call.decline", declined);
            next(anaSocket, "call.ended");

            anaSocket.send(Map.of("type", "call.start", "channelId", channelId, "video", true));
            String answered = next(bobSocket, "call.incoming").get("callId").asString();
            send(bobSocket, "call.accept", answered);
            next(anaSocket, "call.accepted");
            send(bobSocket, "call.hangup", answered);
            next(anaSocket, "call.ended");
        }

        JsonNode messages = bob.browser().get("/api/v1/channels/" + channelId + "/messages")
                .assertStatus(200).json().get("messages");
        List<JsonNode> calls = new java.util.ArrayList<>();
        messages.forEach(message -> {
            if ("CALL".equals(message.get("kind").asString())) {
                calls.add(message);
            }
        });
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).get("authorId").asString()).as("posted as the caller").isEqualTo(ana.userId());
        assertThat(calls.get(0).get("call").get("outcome").asString()).isEqualTo("DECLINED");
        assertThat(calls.get(0).get("body").asString()).isEqualTo("Declined voice call");
        JsonNode completed = calls.get(1).get("call");
        assertThat(completed.get("outcome").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("video").asBoolean()).isTrue();
        assertThat(completed.get("durationSeconds").asInt()).isBetween(0, 10);
        assertThat(calls.get(1).get("body").asString()).startsWith("Video call · 0:");

        assertThat(ana.browser().exchange("PATCH", "/api/v1/channels/" + channelId + "/messages/"
                        + calls.get(1).get("id").asString(), Map.of("body", "rewritten"),
                Map.of("If-Match", "\"1\"", "Idempotency-Key", java.util.UUID.randomUUID().toString()))
                .assertStatus(409).json().get("code").asString()).isEqualTo("message_not_editable");
    }

    @Test
    void callingSomeoneOfflineEndsAtOnceAndADroppedSocketEndsTheCall() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);
        try (TestSocket anaSocket = TestSocket.connect(ana.browser())) {
            start(anaSocket, channelId);
            next(anaSocket, "call.ringing");
            assertThat(next(anaSocket, "call.ended").get("reason").asString()).isEqualTo("unavailable");

            TestSocket bobSocket = TestSocket.connect(bob.browser());
            start(anaSocket, channelId);
            String callId = next(bobSocket, "call.incoming").get("callId").asString();
            send(bobSocket, "call.accept", callId);
            next(anaSocket, "call.accepted");

            bobSocket.close();
            assertThat(next(anaSocket, "call.ended").get("reason").asString()).isEqualTo("disconnected");
        }
    }

    /** Caller and callee on different nodes: signalling crosses nodes through Redis. */
    @Test
    void callsWorkAcrossNodes() {
        if (nodeB == null) {
            nodeB = SecondNode.start(postgres, redis, "--app.calls.ring-timeout=3s");
        }
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String channelId = dm(ana, bob);
        try (TestSocket onA = TestSocket.connect(ana.browser());
                TestSocket onB = TestSocket.connect(bob.browser().on(nodeB.baseUrl()))) {
            start(onA, channelId);
            String callId = next(onB, "call.incoming").get("callId").asString();
            send(onB, "call.accept", callId);
            next(onA, "call.accepted");

            onA.send(Map.of("type", "call.signal", "callId", callId, "payload", Map.of("sdp", Map.of("type", "offer"))));
            assertThat(next(onB, "call.signal").get("payload").get("sdp").get("type").asString()).isEqualTo("offer");

            send(onB, "call.hangup", callId);
            assertThat(next(onA, "call.ended").get("reason").asString()).isEqualTo("hangup");
        }
    }

    @Test
    void iceServersOfferStunByDefault() {
        Session ana = signUp("Ana");
        JsonNode config = ana.browser().get("/api/v1/calls/ice-servers").assertStatus(200).json();
        assertThat(config.get("iceServers").get(0).get("urls").get(0).asString()).startsWith("stun:");
        assertThat(config.get("ttlSeconds").asLong()).isPositive();
    }
}
