package com.connect.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;

/**
 * T13: a stalled client must not hold the server back. Its mailbox is bounded; ephemeral frames are
 * dropped, the first durable frame that does not fit closes it with RESYNC_REQUIRED, and producers never
 * block. Other sockets keep receiving everything.
 */
class ClientConnectionTests {

    private static final int MAX_FRAMES = 4;

    @Test
    void aStalledSocketIsClosedForResyncWithoutBlockingProducers() throws Exception {
        var neverReturns = new CountDownLatch(1);
        var stalled = new FakeSession("stalled", payload -> neverReturns.await(30, TimeUnit.SECONDS));
        var healthy = new FakeSession("healthy", payload -> { });
        var slow = new ClientConnection(stalled, UUID.randomUUID(), "s1", MAX_FRAMES, 1 << 20).start();
        var fast = new ClientConnection(healthy, UUID.randomUUID(), "s2", 64, 1 << 20).start();

        long started = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            Frame frame = Frame.durable("{\"seq\":" + i + "}");
            slow.offer(frame);
            fast.offer(frame);
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(elapsedMillis).as("offers never wait for the stalled writer").isLessThan(1000);
        await(() -> stalled.closedWith != null);
        assertThat(stalled.closedWith).isEqualTo(CloseCodes.RESYNC_REQUIRED);
        assertThat(slow.isClosed()).isTrue();

        await(() -> healthy.sent.size() == 50);
        assertThat(fast.isClosed()).as("the healthy socket is unaffected").isFalse();
        assertThat(healthy.sent).first().isEqualTo("{\"seq\":0}");
        assertThat(healthy.sent).last().isEqualTo("{\"seq\":49}");
        neverReturns.countDown();
        fast.close(CloseStatus.NORMAL);
    }

    @Test
    void ephemeralFramesAreDroppedUnderPressureInsteadOfClosing() throws Exception {
        var session = new FakeSession("busy", payload -> { });
        var connection = new ClientConnection(session, UUID.randomUUID(), "s", MAX_FRAMES, 1 << 20);

        for (int i = 0; i < MAX_FRAMES; i++) {
            assertThat(connection.offer(Frame.durable("{}"))).isTrue();
        }
        assertThat(connection.offer(Frame.ephemeral("{\"typing\":true}"))).isFalse();

        assertThat(connection.isClosed()).isFalse();
        assertThat(connection.droppedEphemeral()).isEqualTo(1);
        assertThat(connection.drainOnce()).isTrue();
        assertThat(connection.queuedFrames()).isEqualTo(MAX_FRAMES - 1);
    }

    @Test
    void theByteBudgetIsEnforcedToo() {
        var session = new FakeSession("bytes", payload -> { });
        var connection = new ClientConnection(session, UUID.randomUUID(), "s", 100, 16);

        assertThat(connection.offer(Frame.durable("0123456789"))).isTrue();
        assertThat(connection.offer(Frame.durable("0123456789"))).isFalse();

        assertThat(connection.isClosed()).isTrue();
        assertThat(session.closedWith).isEqualTo(CloseCodes.RESYNC_REQUIRED);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(condition.getAsBoolean()).as("condition within 5 s").isTrue();
    }
}
