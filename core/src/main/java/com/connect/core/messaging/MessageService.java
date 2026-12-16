package com.connect.core.messaging;

import com.connect.core.community.ChannelSequencer;
import com.connect.core.community.ChannelService;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.messaging.dto.MessagePage;
import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.SendResult;
import com.connect.core.messaging.exception.MessagingException;
import com.connect.core.messaging.model.MessageRow;
import com.connect.core.messaging.model.StoredCommand;
import com.connect.core.messaging.repository.ChannelEventRepository;
import com.connect.core.messaging.repository.CommandRepository;
import com.connect.core.messaging.repository.MessageRepository;
import com.connect.core.shared.id.Uuids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sending and reading messages.
 *
 * <p>A successful send means the message, its channel event and the idempotency record were committed
 * together in one PostgreSQL transaction (spec G1). A retry with the same command id returns the
 * stored result; the same id with a different request is rejected (G2). Sequences are contiguous per
 * channel (G3). No network call happens inside the transaction.
 */
@Service
public class MessageService {

    public static final int MAX_LENGTH = 4000;
    static final String MESSAGE_CREATED = "message.created";
    private static final int MAX_ATTEMPTS = 3;
    private static final String UNKNOWN_USER = "Deleted user";

    private final ChannelSequencer sequencer;
    private final ChannelService channels;
    private final AccountService accounts;
    private final MessageRepository messages;
    private final ChannelEventRepository events;
    private final CommandRepository commands;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;

    public MessageService(ChannelSequencer sequencer, ChannelService channels, AccountService accounts,
            MessageRepository messages, ChannelEventRepository events, CommandRepository commands,
            PlatformTransactionManager transactionManager, JsonMapper json, Clock clock) {
        this.sequencer = sequencer;
        this.channels = channels;
        this.accounts = accounts;
        this.messages = messages;
        this.events = events;
        this.commands = commands;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
    }

    /**
     * Sends a message idempotently. Lock-related failures (deadlock, lock timeout) are retried a bounded
     * number of times with jitter, reusing the same command id so a retry can never double-post.
     */
    public SendResult send(UUID actorId, UUID channelId, UUID commandId, String rawBody) {
        String body = normalize(rawBody);
        byte[] requestHash = hash("message.send", channelId.toString(), body);
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(status -> sendInTransaction(actorId, channelId, commandId, body,
                        requestHash));
            } catch (PessimisticLockingFailureException contention) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw contention;
                }
                backOff(attempt);
            }
        }
    }

    private SendResult sendInTransaction(UUID actorId, UUID channelId, UUID commandId, String body,
            byte[] requestHash) {
        // 1-2: membership (FOR SHARE) then channel row (FOR UPDATE); serialises writers of this channel.
        sequencer.lockForAppend(actorId, channelId);

        // 3: retries see the committed record because they queue behind the channel lock.
        var existing = commands.find(channelId, actorId, commandId);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        // 5-7: allocate the sequence, write projection, event and idempotency record.
        long seq = sequencer.next(channelId);
        Instant now = clock.instant();
        MessageRow row = new MessageRow(Uuids.v7(clock), channelId, actorId, seq, body, 1, now);
        MessageView view = toView(row, displayNames(List.of(actorId)));
        messages.insert(row);
        events.insert(channelId, seq, Uuids.v7(clock), MESSAGE_CREATED, actorId, json.writeValueAsString(Map.of(
                "messageId", row.id(),
                "body", body,
                "createdSeq", Long.toString(seq),
                "version", row.version())), now);
        commands.insert(channelId, actorId, commandId, requestHash, json.writeValueAsString(view), now);
        return new SendResult(view, false);
    }

    private SendResult replay(StoredCommand stored, byte[] requestHash) {
        if (!Arrays.equals(stored.requestHash(), requestHash)) {
            throw MessagingException.idempotencyKeyReused();
        }
        return new SendResult(json.readValue(stored.resultJson(), MessageView.class), true);
    }

    /**
     * A page of history older than {@code before} (exclusive), oldest first. The page and the channel
     * head come from one REPEATABLE READ snapshot, so a client can subscribe for events after
     * {@code head} without missing or double-applying anything.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MessagePage history(UUID actorId, UUID channelId, Long before, int limit) {
        channels.get(actorId, channelId);
        long head = sequencer.head(channelId);
        long cursor = before == null ? Long.MAX_VALUE : before;

        List<MessageRow> newestFirst = messages.findBefore(channelId, cursor, limit + 1);
        boolean hasMore = newestFirst.size() > limit;
        List<MessageRow> page = new ArrayList<>(newestFirst.subList(0, Math.min(limit, newestFirst.size())));
        Collections.reverse(page);

        Map<UUID, String> names = displayNames(page.stream().map(MessageRow::authorId).distinct().toList());
        List<MessageView> views = page.stream().map(row -> toView(row, names)).toList();
        String nextBefore = page.isEmpty() ? "0" : Long.toString(page.getFirst().seq());
        return new MessagePage(views, hasMore, nextBefore, Long.toString(head));
    }

    private Map<UUID, String> displayNames(List<UUID> userIds) {
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, UserSummary> summaries = accounts.summaries(userIds);
        for (UUID id : userIds) {
            UserSummary summary = summaries.get(id);
            names.put(id, summary == null ? UNKNOWN_USER : summary.displayName());
        }
        return names;
    }

    private static MessageView toView(MessageRow row, Map<UUID, String> names) {
        return new MessageView(row.id(), row.channelId(), Long.toString(row.seq()), row.authorId(),
                names.getOrDefault(row.authorId(), UNKNOWN_USER), row.body(), row.version(), row.createdAt());
    }

    /** Trims surrounding whitespace, unifies line endings and enforces 1..4000 characters (code points). */
    static String normalize(String raw) {
        String body = raw == null ? "" : raw.replace("\r\n", "\n").strip();
        if (body.isEmpty()) {
            throw MessagingException.emptyMessage();
        }
        if (body.codePointCount(0, body.length()) > MAX_LENGTH) {
            throw MessagingException.messageTooLong(MAX_LENGTH);
        }
        return body;
    }

    /** Canonical request hash: command kind, target and normalised payload. */
    private static byte[] hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                digest.update(part.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void backOff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 50) * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying a send", interrupted);
        }
    }
}
