package com.connect.api.messaging;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.core.messaging.MessageService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class SendTransactionTests extends IntegrationTest {

    @Autowired
    MessageService messages;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    /**
     * T04: the message, its event, the idempotency record and the sequence counter are one unit. If the
     * surrounding transaction rolls back after the message was written, none of them remain.
     */
    @Test
    void aRolledBackSendLeavesNoTrace() {
        Session ana = signUp("Ana");
        UUID channelId = UUID.fromString(generalChannel(ana));
        UUID actorId = UUID.fromString(ana.userId());
        UUID commandId = UUID.randomUUID();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            messages.send(actorId, channelId, commandId, "never committed");
            assertThat(count("select count(*) from messages where channel_id = ?", channelId))
                    .as("visible inside the transaction").isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(count("select count(*) from messages where channel_id = ?", channelId)).isZero();
        assertThat(count("select count(*) from channel_events where channel_id = ?", channelId)).isZero();
        assertThat(count("select count(*) from commands where channel_id = ?", channelId)).isZero();
        assertThat(count("select count(*) from outbox where channel_id = ?", channelId))
                .as("no outbox row, so nothing is ever published for it").isZero();
        assertThat(count("select event_head from channels where id = ?", channelId))
                .as("a transactional counter rolls back, unlike a database SEQUENCE").isZero();

        // The same command id is then still free: a client retry after a failure succeeds normally.
        var result = messages.send(actorId, channelId, commandId, "never committed");
        assertThat(result.replayed()).isFalse();
        assertThat(result.message().seq()).isEqualTo("1");
    }

    /**
     * Why the row lock exists: the naive "read MAX(seq) + 1, then insert" allocation loses an update as
     * soon as two writers read before either writes. A barrier makes the interleaving deterministic.
     */
    @Test
    void naiveMaxPlusOneAllocationCollidesUnderConcurrency() throws Exception {
        Session ana = signUp("Ana");
        UUID channelId = UUID.fromString(generalChannel(ana));
        UUID authorId = UUID.fromString(ana.userId());
        var bothRead = new CyclicBarrier(2);
        var template = new TransactionTemplate(transactionManager);

        List<Future<String>> outcomes = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                outcomes.add(pool.submit(() -> template.execute(status -> {
                    long next = jdbc.sql("select coalesce(max(created_seq), 0) + 1 from messages where channel_id = ?")
                            .param(channelId).query(Long.class).single();
                    await(bothRead);
                    try {
                        jdbc.sql("""
                                        insert into messages (id, channel_id, author_id, created_seq, body, created_at)
                                        values (?, ?, ?, ?, 'naive', now())""")
                                .params(UUID.randomUUID(), channelId, authorId, next).update();
                        return "inserted seq " + next;
                    } catch (DuplicateKeyException collision) {
                        status.setRollbackOnly();
                        return "duplicate seq " + next;
                    }
                })));
            }
            List<String> results = new ArrayList<>();
            for (Future<String> outcome : outcomes) {
                results.add(outcome.get(30, TimeUnit.SECONDS));
            }

            assertThat(results).containsExactlyInAnyOrder("inserted seq 1", "duplicate seq 1");
        }
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query(Long.class).single();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
