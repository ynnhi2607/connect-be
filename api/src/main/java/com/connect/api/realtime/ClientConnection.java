package com.connect.api.realtime;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * One browser socket. Producers (event fan-out, request handling) only enqueue into a bounded mailbox
 * and never block; a single virtual thread per socket is the only writer. A slow or stalled client
 * therefore cannot slow down fan-out to anyone else: when its mailbox is full, ephemeral frames are
 * dropped and a durable frame closes the socket with RESYNC_REQUIRED so the client reloads instead of
 * silently missing events.
 */
final class ClientConnection {

    private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);

    private final String id;
    private final UUID userId;
    private final String httpSessionId;
    private final WebSocketSession session;
    private final int maxFrames;
    private final long maxBytes;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final ArrayDeque<Frame> mailbox = new ArrayDeque<>();
    private long queuedBytes;
    private boolean closed;

    /** channelId -> serverId of each live subscription. */
    private final Map<UUID, UUID> subscriptions = new ConcurrentHashMap<>();
    private final AtomicLong droppedEphemeral = new AtomicLong();
    private volatile long lastSeenNanos = System.nanoTime();
    private volatile int protocolErrors;

    ClientConnection(WebSocketSession session, UUID userId, String httpSessionId, int maxFrames, long maxBytes) {
        this.id = session.getId();
        this.session = session;
        this.userId = userId;
        this.httpSessionId = httpSessionId;
        this.maxFrames = maxFrames;
        this.maxBytes = maxBytes;
    }

    /** Starts the single writer. Separate from the constructor so tests can drive {@link #drainOnce}. */
    ClientConnection start() {
        Thread.ofVirtual().name("ws-writer-" + id).start(this::writeLoop);
        return this;
    }

    /**
     * Enqueues a frame without blocking.
     *
     * @return false if the frame was not accepted (connection closed, ephemeral dropped, or overflow)
     */
    boolean offer(Frame frame) {
        boolean overflow;
        lock.lock();
        try {
            if (closed) {
                return false;
            }
            boolean fits = mailbox.size() < maxFrames && queuedBytes + frame.bytes() <= maxBytes;
            if (fits) {
                mailbox.addLast(frame);
                queuedBytes += frame.bytes();
                notEmpty.signal();
                return true;
            }
            if (!frame.durable()) {
                droppedEphemeral.incrementAndGet();
                return false;
            }
            overflow = true;
        } finally {
            lock.unlock();
        }
        if (overflow) {
            log.info("Closing slow socket {} of user {}: mailbox full ({} frames)", id, userId, maxFrames);
            close(CloseCodes.RESYNC_REQUIRED);
        }
        return false;
    }

    private void writeLoop() {
        try {
            while (drainOnce()) {
                // keep writing until closed
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits for one frame and writes it. @return false once the connection is closed. */
    boolean drainOnce() throws InterruptedException {
        Frame frame;
        lock.lock();
        try {
            while (mailbox.isEmpty() && !closed) {
                notEmpty.await();
            }
            if (closed) {
                return false;
            }
            frame = mailbox.pollFirst();
            queuedBytes -= frame.bytes();
        } finally {
            lock.unlock();
        }
        try {
            session.sendMessage(new TextMessage(frame.text()));
            return true;
        } catch (IOException | IllegalStateException sendFailed) {
            log.debug("Send failed on socket {}; closing", id, sendFailed);
            close(CloseStatus.SESSION_NOT_RELIABLE);
            return false;
        }
    }

    void close(CloseStatus status) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            mailbox.clear();
            queuedBytes = 0;
            notEmpty.signalAll();
        } finally {
            lock.unlock();
        }
        try {
            session.close(status);
        } catch (IOException | IllegalStateException ignored) {
            // Already closing; nothing else to release.
        }
    }

    boolean isClosed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    void touch() {
        lastSeenNanos = System.nanoTime();
    }

    boolean idleLongerThan(long nanos) {
        return System.nanoTime() - lastSeenNanos > nanos;
    }

    int recordProtocolError() {
        return ++protocolErrors;
    }

    String id() {
        return id;
    }

    UUID userId() {
        return userId;
    }

    String httpSessionId() {
        return httpSessionId;
    }

    Map<UUID, UUID> subscriptions() {
        return subscriptions;
    }

    long droppedEphemeral() {
        return droppedEphemeral.get();
    }

    int queuedFrames() {
        lock.lock();
        try {
            return mailbox.size();
        } finally {
            lock.unlock();
        }
    }
}
