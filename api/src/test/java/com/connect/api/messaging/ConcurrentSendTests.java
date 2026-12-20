package com.connect.api.messaging;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.SecondNode;
import com.connect.api.support.TestBrowser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * Spec T01/T02 across two independent application instances sharing PostgreSQL and Redis. Correctness
 * must come from the database (row lock + idempotency table), not from anything in-process.
 */
class ConcurrentSendTests extends IntegrationTest {

    private static SecondNode nodeB;

    @Autowired
    PostgreSQLContainer postgres;

    @Autowired
    @Qualifier("redis")
    GenericContainer<?> redis;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startSecondNode() {
        if (nodeB == null) {
            // Configured like production (lite profile, no Kafka beans at all).
            nodeB = SecondNode.start(postgres, redis, "--app.stream.transport=redis",
                    "--spring.autoconfigure.exclude=org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration");
        }
    }

    @AfterAll
    static void stopSecondNode() {
        if (nodeB != null) {
            nodeB.close();
            nodeB = null;
        }
    }

    /** T01: 100 simultaneous writers in one channel through two nodes. */
    @Test
    void concurrentWritersGetUniqueContiguousSequences() throws Exception {
        int users = 20;
        int messagesPerUser = 5;
        Session owner = signUp("Owner");
        String channelId = generalChannel(owner);
        List<Session> writers = new ArrayList<>();
        for (int i = 0; i < users; i++) {
            Session writer = signUp("Writer" + i);
            join(owner, writer, channelId);
            writers.add(writer);
        }

        List<Callable<JsonNode>> sends = new ArrayList<>();
        for (int i = 0; i < users; i++) {
            Session writer = writers.get(i);
            for (int m = 0; m < messagesPerUser; m++) {
                // Alternate nodes: the same session cookie is valid on both (sessions live in Redis).
                TestBrowser browser = (i + m) % 2 == 0 ? writer.browser() : writer.browser().on(nodeB.baseUrl());
                String body = "writer " + i + " message " + m;
                sends.add(() -> send(browser, channelId, body).assertStatus(201).json());
            }
        }

        List<JsonNode> results = runTogether(sends);

        int total = users * messagesPerUser;
        List<Long> seqs = results.stream().map(r -> Long.parseLong(r.get("seq").asString())).sorted().toList();
        assertThat(seqs).containsExactlyElementsOf(LongStream.rangeClosed(1, total).boxed().toList());
        assertThat(count("select count(*) from messages where channel_id = ?", channelId)).isEqualTo(total);
        assertThat(count("select count(*) from channel_events where channel_id = ?", channelId)).isEqualTo(total);
        assertThat(count("select event_head from channels where id = ?", channelId)).isEqualTo(total);
        assertThat(count("select count(*) from commands where channel_id = ?", channelId)).isEqualTo(total);
        assertThat(count("select count(*) from outbox where channel_id = ?", channelId))
                .as("one outbox row per event, written in the same transaction").isEqualTo(total);
        assertThat(jdbc.sql("select seq from outbox where channel_id = ? order by id")
                .param(UUID.fromString(channelId)).query(Long.class).list())
                .as("outbox id order follows commit order within the channel")
                .containsExactlyElementsOf(LongStream.rangeClosed(1, total).boxed().toList());
    }

    /** T02: 50 parallel retries of one command across both nodes produce one message and one event. */
    @Test
    void concurrentRetriesOfOneCommandCommitExactlyOnce() throws Exception {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String key = UUID.randomUUID().toString();

        List<Callable<TestBrowser.Response>> retries = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            TestBrowser browser = i % 2 == 0 ? ana.browser() : ana.browser().on(nodeB.baseUrl());
            retries.add(() -> send(browser, channelId, key, "exactly once"));
        }

        List<TestBrowser.Response> responses = runTogether(retries);

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(49);
        var distinct = new HashSet<String>();
        responses.forEach(r -> distinct.add(r.json().get("id").asString() + "@" + r.json().get("seq").asString()));
        assertThat(distinct).as("every reply carries the same message id and seq").hasSize(1);
        assertThat(count("select count(*) from messages where channel_id = ?", channelId)).isEqualTo(1);
        assertThat(count("select count(*) from channel_events where channel_id = ?", channelId)).isEqualTo(1);
    }

    /** T05: concurrent edits of one version through both nodes: exactly one wins, the rest conflict. */
    @Test
    void concurrentEditsOfTheSameVersionHaveExactlyOneWinner() throws Exception {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String messageId = send(ana.browser(), channelId, "original").assertStatus(201).json().get("id").asString();
        String path = "/api/v1/channels/" + channelId + "/messages/" + messageId;

        List<Callable<TestBrowser.Response>> edits = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            TestBrowser browser = i % 2 == 0 ? ana.browser() : ana.browser().on(nodeB.baseUrl());
            String body = "edit " + i;
            edits.add(() -> browser.exchange("PATCH", path, Map.of("body", body),
                    Map.of("Idempotency-Key", UUID.randomUUID().toString(), "If-Match", "\"1\"")));
        }

        List<TestBrowser.Response> responses = runTogether(edits);

        assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .allSatisfy(r -> assertThat(r.json().get("code").asString()).isEqualTo("version_conflict"))
                .hasSize(9);
        assertThat(count("select count(*) from channel_events where channel_id = ? and type = 'message.updated'",
                channelId)).isEqualTo(1);
        assertThat(count("select version from messages where channel_id = ?", channelId)).isEqualTo(2);
    }

    /**
     * T06 (reactions): a storm of concurrent add/remove requests from several users through both nodes.
     * The table never holds duplicates, and replaying the event log reproduces the table exactly, which
     * also proves no "added" event was recorded for a reaction that was already present.
     */
    @Test
    void concurrentReactionStormKeepsEventsAndStateConsistent() throws Exception {
        Session owner = signUp("Owner");
        String channelId = generalChannel(owner);
        List<Session> reactors = new ArrayList<>(List.of(owner));
        for (int i = 0; i < 2; i++) {
            Session reactor = signUp("Reactor" + i);
            join(owner, reactor, channelId);
            reactors.add(reactor);
        }
        String messageId = send(owner.browser(), channelId, "react!").assertStatus(201).json().get("id").asString();
        String reactionPath = "/api/v1/channels/" + channelId + "/messages/" + messageId + "/reactions/%F0%9F%94%A5";

        List<Callable<Integer>> operations = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            Session reactor = reactors.get(i % reactors.size());
            TestBrowser browser = i % 2 == 0 ? reactor.browser() : reactor.browser().on(nodeB.baseUrl());
            String method = (i / reactors.size()) % 2 == 0 ? "PUT" : "DELETE";
            operations.add(() -> browser.exchange(method, reactionPath, null,
                    Map.of("Idempotency-Key", UUID.randomUUID().toString())).status());
        }

        assertThat(runTogether(operations)).containsOnly(200);

        var present = new HashSet<String>();
        List<Map<String, Object>> events = jdbc.sql("""
                        select type, payload ->> 'userId' as user_id from channel_events
                        where channel_id = ? and type like 'reaction.%' order by seq""")
                .param(UUID.fromString(channelId)).query().listOfRows();
        for (Map<String, Object> event : events) {
            String user = (String) event.get("user_id");
            boolean changed = "reaction.added".equals(event.get("type")) ? present.add(user) : present.remove(user);
            assertThat(changed).as("event %s for %s must change state", event.get("type"), user).isTrue();
        }
        List<String> stored = jdbc.sql("select user_id::text from reactions where message_id = ?")
                .param(UUID.fromString(messageId)).query(String.class).list();
        assertThat(stored).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(present);
    }

    private long count(String sql, String channelId) {
        return jdbc.sql(sql).param(UUID.fromString(channelId)).query(Long.class).single();
    }

    private static void join(Session owner, Session joiner, String channelId) {
        String serverId = owner.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        joiner.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    /** Releases all tasks at once (latch) on virtual threads and waits for every result. */
    private static <T> List<T> runTogether(List<Callable<T>> tasks) throws Exception {
        var start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        List<T> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            start.countDown();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
        }
        return results;
    }
}
