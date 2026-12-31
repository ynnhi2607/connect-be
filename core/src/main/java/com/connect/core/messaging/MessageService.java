package com.connect.core.messaging;

import com.connect.core.community.ChannelSequencer;
import com.connect.core.community.ChannelService;
import com.connect.core.messaging.dto.MessagePage;
import com.connect.core.messaging.dto.CallSummary;
import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.SendResult;
import com.connect.core.messaging.exception.MessagingException;
import com.connect.core.messaging.model.MessageRow;
import com.connect.core.messaging.repository.MessageRepository;
import com.connect.core.shared.id.Uuids;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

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

    private final ChannelCommands commands;
    private final ChannelSequencer sequencer;
    private final ChannelService channels;
    private final MessageRepository messages;
    private final MessageViews views;
    private final Clock clock;

    MessageService(ChannelCommands commands, ChannelSequencer sequencer, ChannelService channels,
            MessageRepository messages, MessageViews views, Clock clock) {
        this.commands = commands;
        this.sequencer = sequencer;
        this.channels = channels;
        this.messages = messages;
        this.views = views;
        this.clock = clock;
    }

    /** Sends a message idempotently; see {@link ChannelCommands} for the transaction steps. */
    public SendResult send(UUID actorId, UUID channelId, UUID commandId, String rawBody) {
        String body = normalize(rawBody);
        var outcome = commands.execute(actorId, channelId, commandId, "message.send", List.of(body),
                MessageView.class, lock -> {
                    UUID messageId = Uuids.v7(clock);
                    Instant now = clock.instant();
                    String authorName = views.displayName(actorId);
                    long seq = commands.appendEvent(channelId, "message.created", actorId, allocated -> Map.of(
                            "messageId", messageId,
                            "authorName", authorName,
                            "body", body,
                            "createdSeq", Long.toString(allocated),
                            "version", 1,
                            "createdAt", now.toString()));
                    MessageRow row = MessageRow.created(messageId, channelId, actorId, seq, body, now);
                    messages.insert(row);
                    return views.created(row, authorName);
                });
        return new SendResult(outcome.result(), outcome.replayed());
    }

    /**
     * Posts the summary of a finished 1:1 call in its conversation, as the caller. Idempotent per call
     * (the call id is the command id), so a retried end never posts twice.
     */
    public MessageView postCallSummary(UUID callerId, UUID channelId, UUID callId, CallSummary call) {
        String body = call.describe();
        return commands.execute(callerId, channelId, callId, "message.call",
                List.of(call.outcome(), Boolean.toString(call.video()), String.valueOf(call.durationSeconds())),
                MessageView.class, lock -> {
                    UUID messageId = Uuids.v7(clock);
                    Instant now = clock.instant();
                    String authorName = views.displayName(callerId);
                    Map<String, Object> summary = new java.util.LinkedHashMap<>();
                    summary.put("outcome", call.outcome());
                    summary.put("video", call.video());
                    summary.put("durationSeconds", call.durationSeconds());
                    long seq = commands.appendEvent(channelId, "message.created", callerId, allocated -> Map.of(
                            "messageId", messageId,
                            "authorName", authorName,
                            "body", body,
                            "createdSeq", Long.toString(allocated),
                            "version", 1,
                            "createdAt", now.toString(),
                            "kind", "CALL",
                            "call", summary));
                    MessageRow row = MessageRow.call(messageId, channelId, callerId, seq, call, now);
                    messages.insert(row);
                    return views.created(row, authorName);
                }).result();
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

        String nextBefore = page.isEmpty() ? "0" : Long.toString(page.getFirst().seq());
        return new MessagePage(views.of(page, actorId), hasMore, nextBefore, Long.toString(head));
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
}
