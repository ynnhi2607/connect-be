package com.connect.core.messaging;

import com.connect.core.community.ChannelSequencer;
import com.connect.core.community.ChannelSequencer.AppendLock;
import com.connect.core.messaging.dto.ChannelEventCommitted;
import com.connect.core.messaging.dto.ChannelEventEnvelope;
import com.connect.core.messaging.exception.MessagingException;
import com.connect.core.messaging.model.StoredCommand;
import com.connect.core.messaging.repository.ChannelEventRepository;
import com.connect.core.messaging.repository.CommandRepository;
import com.connect.core.shared.id.Uuids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.LongFunction;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The single write path for durable channel changes (send, edit, delete, reactions):
 *
 * <ol>
 *   <li>one transaction per attempt; lock contention is retried with jitter, reusing the command id;
 *   <li>membership share lock, then channel row lock ({@link ChannelSequencer#lockForAppend});
 *   <li>idempotency check: a stored result for the same request is replayed, a different request under
 *       the same id is rejected;
 *   <li>the action, which appends zero (no-op) or one event through {@link #appendEvent};
 *   <li>the result is stored as the canonical answer for this command id.
 * </ol>
 */
@Component
class ChannelCommands {

    private static final int MAX_ATTEMPTS = 3;

    record Outcome<T>(T result, boolean replayed) {
    }

    private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {
    };

    private final ChannelSequencer sequencer;
    private final CommandRepository commands;
    private final ChannelEventRepository events;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher publisher;
    private final JsonMapper json;
    private final Clock clock;

    ChannelCommands(ChannelSequencer sequencer, CommandRepository commands, ChannelEventRepository events,
            PlatformTransactionManager transactionManager, ApplicationEventPublisher publisher, JsonMapper json,
            Clock clock) {
        this.sequencer = sequencer;
        this.commands = commands;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
    }

    /**
     * @param kind         command type; part of the request hash so one id cannot serve two kinds
     * @param requestParts normalised request content that defines "the same request"
     */
    <T> Outcome<T> execute(UUID actorId, UUID channelId, UUID commandId, String kind, List<String> requestParts,
            Class<T> resultType, Function<AppendLock, T> action) {
        byte[] requestHash = hash(kind, channelId, requestParts);
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(status -> {
                    AppendLock lock = sequencer.lockForAppend(actorId, channelId);
                    var existing = commands.find(channelId, actorId, commandId);
                    if (existing.isPresent()) {
                        return replay(existing.get(), requestHash, resultType);
                    }
                    T result = action.apply(lock);
                    commands.insert(channelId, actorId, commandId, requestHash, json.writeValueAsString(result),
                            clock.instant());
                    return new Outcome<>(result, false);
                });
            } catch (PessimisticLockingFailureException contention) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw contention;
                }
                backOff(attempt);
            }
        }
    }

    /**
     * Allocates the next channel sequence and records the event. Only callable from within
     * {@link #execute}, i.e. while the channel lock is held.
     *
     * @return the allocated sequence
     */
    long appendEvent(UUID channelId, String type, UUID actorId, LongFunction<Map<String, Object>> payload) {
        long seq = sequencer.next(channelId);
        UUID eventId = Uuids.v7(clock);
        Instant now = clock.instant();
        String payloadJson = json.writeValueAsString(payload.apply(seq));
        events.insert(channelId, seq, eventId, type, actorId, payloadJson, now);
        // Announced only after commit (listeners use AFTER_COMMIT); the JSON round trip makes the live
        // payload identical to what catch-up later reads from the log.
        publisher.publishEvent(new ChannelEventCommitted(new ChannelEventEnvelope(ChannelEventEnvelope.SCHEMA_VERSION,
                eventId, channelId, Long.toString(seq), type, actorId, now, json.readValue(payloadJson, PAYLOAD))));
        return seq;
    }

    private <T> Outcome<T> replay(StoredCommand stored, byte[] requestHash, Class<T> resultType) {
        if (!Arrays.equals(stored.requestHash(), requestHash)) {
            throw MessagingException.idempotencyKeyReused();
        }
        return new Outcome<>(json.readValue(stored.resultJson(), resultType), true);
    }

    private static byte[] hash(String kind, UUID channelId, List<String> parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : prepend(kind, channelId.toString(), parts)) {
                digest.update(part.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static List<String> prepend(String kind, String channel, List<String> parts) {
        var all = new ArrayList<String>(parts.size() + 2);
        all.add(kind);
        all.add(channel);
        all.addAll(parts);
        return all;
    }

    private static void backOff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 50) * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying a command", interrupted);
        }
    }
}
