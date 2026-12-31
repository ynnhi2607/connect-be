package com.connect.core.messaging;

import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.SendResult;
import com.connect.core.messaging.exception.MessagingException;
import com.connect.core.messaging.model.MessageRow;
import com.connect.core.messaging.repository.MessageRepository;
import com.connect.core.messaging.repository.ReactionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Edits, deletions and reactions. Every effective change is a channel event with its own sequence,
 * written through the same locked, idempotent path as sending. Requests that would not change anything
 * (same body, already deleted, reaction already in the desired state) are no-ops: they succeed, return
 * the current state and allocate no sequence.
 */
@Service
public class MessageMutationService {

    public static final int MAX_DISTINCT_REACTIONS = 20;
    /** Emoji: up to 16 code points, no letters, digits, spaces or control characters (ZWJ/VS16 allowed). */
    private static final Pattern EMOJI = Pattern.compile("[^\\p{L}\\p{N}\\p{Z}\\p{Cc}]{1,16}");

    private final ChannelCommands commands;
    private final MessageRepository messages;
    private final ReactionRepository reactions;
    private final MessageViews views;
    private final Clock clock;

    MessageMutationService(ChannelCommands commands, MessageRepository messages, ReactionRepository reactions,
            MessageViews views, Clock clock) {
        this.commands = commands;
        this.messages = messages;
        this.reactions = reactions;
        this.views = views;
        this.clock = clock;
    }

    /**
     * Optimistic concurrency on top of the channel lock: the edit applies only if {@code expectedVersion}
     * is still current, so two people editing the same version cannot silently overwrite each other.
     */
    public SendResult edit(UUID actorId, UUID channelId, UUID messageId, UUID commandId, int expectedVersion,
            String rawBody) {
        String body = MessageService.normalize(rawBody);
        var outcome = commands.execute(actorId, channelId, commandId, "message.edit",
                List.of(messageId.toString(), Integer.toString(expectedVersion), body), MessageView.class, lock -> {
                    MessageRow row = load(channelId, messageId);
                    if (row.isDeleted()) {
                        throw MessagingException.messageDeleted();
                    }
                    if (row.isCall()) {
                        throw MessagingException.notEditable();
                    }
                    if (!row.authorId().equals(actorId)) {
                        throw MessagingException.notMessageAuthor();
                    }
                    if (row.version() != expectedVersion) {
                        throw MessagingException.versionConflict(row.version());
                    }
                    if (row.body().equals(body)) {
                        return views.of(row, actorId);
                    }
                    Instant now = clock.instant();
                    int version = messages.updateBody(messageId, body, now);
                    commands.appendEvent(channelId, "message.updated", actorId, seq -> Map.of(
                            "messageId", messageId,
                            "body", body,
                            "version", version,
                            "editedAt", now.toString()));
                    return views.of(row.edited(body, version, now), actorId);
                });
        return new SendResult(outcome.result(), outcome.replayed());
    }

    /** Tombstones a message (content erased, reactions removed). Author or moderator; repeat is a no-op. */
    public SendResult delete(UUID actorId, UUID channelId, UUID messageId, UUID commandId) {
        var outcome = commands.execute(actorId, channelId, commandId, "message.delete",
                List.of(messageId.toString()), MessageView.class, lock -> {
                    MessageRow row = load(channelId, messageId);
                    if (row.isDeleted()) {
                        return views.of(row, actorId);
                    }
                    if (!row.authorId().equals(actorId) && !lock.role().canModerate()) {
                        throw MessagingException.cannotDeleteMessage();
                    }
                    Instant now = clock.instant();
                    reactions.removeAll(messageId);
                    int version = messages.tombstone(messageId, now);
                    commands.appendEvent(channelId, "message.deleted", actorId, seq -> Map.of(
                            "messageId", messageId,
                            "version", version));
                    return views.of(row.tombstone(version, now), actorId);
                });
        return new SendResult(outcome.result(), outcome.replayed());
    }

    /**
     * Sets the caller's reaction to the desired state ({@code present}). There is no toggle: retries and
     * duplicates converge on the same state, and the primary key prevents duplicate rows.
     */
    public SendResult react(UUID actorId, UUID channelId, UUID messageId, UUID commandId, String rawEmoji,
            boolean present) {
        String emoji = validateEmoji(rawEmoji);
        String kind = present ? "reaction.add" : "reaction.remove";
        var outcome = commands.execute(actorId, channelId, commandId, kind, List.of(messageId.toString(), emoji),
                MessageView.class, lock -> {
                    MessageRow row = load(channelId, messageId);
                    if (row.isDeleted()) {
                        throw MessagingException.messageDeleted();
                    }
                    boolean changed;
                    if (present) {
                        if (!reactions.exists(messageId, emoji)
                                && reactions.distinctEmojiCount(messageId) >= MAX_DISTINCT_REACTIONS) {
                            throw MessagingException.tooManyReactions(MAX_DISTINCT_REACTIONS);
                        }
                        changed = reactions.addIfAbsent(messageId, actorId, emoji, clock.instant());
                    } else {
                        changed = reactions.remove(messageId, actorId, emoji);
                    }
                    if (changed) {
                        // Canonical state, not just a delta: clients set the count instead of adding to it,
                        // so mixing REST snapshots with events in sequence order cannot double count.
                        long count = reactions.count(messageId, emoji);
                        commands.appendEvent(channelId, present ? "reaction.added" : "reaction.removed", actorId,
                                seq -> Map.of("messageId", messageId, "emoji", emoji, "userId", actorId, "count", count));
                    }
                    return views.of(row, actorId);
                });
        return new SendResult(outcome.result(), outcome.replayed());
    }

    private MessageRow load(UUID channelId, UUID messageId) {
        return messages.findForUpdate(channelId, messageId).orElseThrow(MessagingException::messageNotFound);
    }

    static String validateEmoji(String raw) {
        if (raw == null || !EMOJI.matcher(raw).matches() || raw.codePointCount(0, raw.length()) > 16) {
            throw MessagingException.invalidEmoji();
        }
        return raw;
    }
}
