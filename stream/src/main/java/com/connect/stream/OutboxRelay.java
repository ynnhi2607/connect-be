package com.connect.stream;

import com.connect.core.messaging.Outbox;
import com.connect.core.messaging.dto.PendingEvent;
import com.connect.stream.StreamFaults.SimulatedCrash;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.NestedExceptionUtils;

/**
 * Publishes committed outbox rows to the {@link EventTransport}, at least once and in outbox order.
 *
 * <ul>
 *   <li>One active relay cluster-wide ({@link RelayLeadership}); the others stand by.
 *   <li>Scans pending rows by ascending id, sends them, awaits each acknowledgement in order and only
 *       then marks them published. A crash between acknowledgement and mark republishes (duplicates are
 *       handled downstream); nothing is lost because the row stays pending.
 *   <li>A failing row is never skipped: it blocks the rows behind it (head-of-line), its attempts and
 *       last error are recorded and the relay backs off exponentially. Pending count and age expose it.
 *   <li>No transaction is held open while waiting for a broker.
 * </ul>
 */
public final class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration PURGE_INTERVAL = Duration.ofMinutes(10);

    private final DataSource dataSource;
    private final Outbox outbox;
    private final EventTransport transport;
    private final EventCodec codec;
    private final StreamFaults faults;
    private final StreamProperties.Relay settings;
    private final Clock clock;

    private volatile boolean running;
    private volatile boolean leader;
    private Thread worker;
    private int consecutiveFailures;
    private Instant nextPurge = Instant.MIN;

    public OutboxRelay(DataSource dataSource, Outbox outbox, EventTransport transport, EventCodec codec,
            StreamFaults faults, StreamProperties.Relay settings, Clock clock) {
        this.dataSource = dataSource;
        this.outbox = outbox;
        this.transport = transport;
        this.codec = codec;
        this.faults = faults;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        worker = Thread.ofPlatform().name("outbox-relay").daemon().start(this::run);
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(Duration.ofSeconds(10));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stop late, start early relative to other lifecycle beans (the web server stops first). */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1024;
    }

    public boolean isLeader() {
        return leader;
    }

    private void run() {
        while (running) {
            try (RelayLeadership leadership = RelayLeadership.tryAcquire(dataSource)) {
                if (leadership == null) {
                    pause(settings.standbyPoll());
                    continue;
                }
                leader = true;
                log.info("Outbox relay is the leader");
                lead(leadership);
            } catch (SimulatedCrash crash) {
                log.warn("{}; leadership released, restarting", crash.getMessage());
            } catch (Exception failure) {
                if (running) {
                    log.warn("Outbox relay lost its connection or leadership; retrying", failure);
                    pause(settings.standbyPoll());
                }
            } finally {
                leader = false;
            }
        }
    }

    private void lead(RelayLeadership leadership) throws Exception {
        while (running) {
            leadership.verify();
            purgeIfDue();
            int published = drainOnce();
            if (published == 0 && consecutiveFailures == 0) {
                leadership.awaitWork(settings.idlePoll());
            }
        }
    }

    /** Publishes one batch. @return rows published */
    int drainOnce() {
        List<PendingEvent> batch = outbox.pending(settings.batchSize());
        if (batch.isEmpty()) {
            return 0;
        }
        List<CompletableFuture<?>> sends = new ArrayList<>(batch.size());
        for (PendingEvent pending : batch) {
            CompletableFuture<?> send = transport.send(codec.encode(pending.event()));
            sends.add(send);
            if (send.isCompletedExceptionally()) {
                break;
            }
        }
        // A SimulatedCrash escapes before anything is marked, like a process dying after the broker
        // acknowledged: the rows stay pending and are published again by the next leader.
        List<Long> acknowledged = new ArrayList<>(sends.size());
        for (int i = 0; i < sends.size(); i++) {
            PendingEvent pending = batch.get(i);
            try {
                sends.get(i).get(settings.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (ExecutionException | TimeoutException failure) {
                Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
                if (cause instanceof SimulatedCrash crash) {
                    throw crash;
                }
                outbox.markPublished(acknowledged);
                fail(pending, cause);
                return acknowledged.size();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                outbox.markPublished(acknowledged);
                return acknowledged.size();
            }
            faults.afterPublish(pending.event());
            acknowledged.add(pending.outboxId());
        }
        outbox.markPublished(acknowledged);
        consecutiveFailures = 0;
        return acknowledged.size();
    }

    private void fail(PendingEvent pending, Throwable cause) {
        consecutiveFailures++;
        Duration backoff = backoff(consecutiveFailures);
        Throwable root = NestedExceptionUtils.getMostSpecificCause(cause);
        String error = root.getClass().getSimpleName() + ": " + root.getMessage();
        outbox.recordFailure(pending.outboxId(), error, clock.instant().plus(backoff));
        log.warn("Publishing outbox row {} (channel {}, seq {}) failed, attempt {}; retrying in {}: {}",
                pending.outboxId(), pending.event().channelId(), pending.event().seq(), consecutiveFailures,
                backoff, error);
        pause(backoff);
    }

    private Duration backoff(int failures) {
        long initial = settings.initialBackoff().toMillis();
        long capped = Math.min(settings.maxBackoff().toMillis(), initial << Math.min(failures - 1, 20));
        return Duration.ofMillis(capped);
    }

    private void purgeIfDue() {
        Instant now = clock.instant();
        if (now.isBefore(nextPurge)) {
            return;
        }
        nextPurge = now.plus(PURGE_INTERVAL);
        int purged = outbox.purgePublishedBefore(now.minus(settings.retention()));
        if (purged > 0) {
            log.info("Purged {} published outbox rows", purged);
        }
    }

    private void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
