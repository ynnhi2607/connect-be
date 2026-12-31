package com.connect.core.notification;

import com.connect.core.community.CommunityDirectory;
import com.connect.core.identity.AccountService;
import com.connect.core.messaging.dto.ChannelEventEnvelope;
import com.connect.core.notification.repository.NotificationRepository;
import com.connect.core.shared.id.Uuids;
import com.connect.core.social.RelationshipService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stream consumer that turns {@code @username} in new messages into notifications. Delivery is at least
 * once, so the inbox row and the notifications commit together and a redelivered event changes
 * nothing; {@code UNIQUE(user, event, kind)} is a second guard.
 *
 * <p>Nobody is notified about a channel they cannot read (a mention in a private channel or a group
 * they are not in), about their own message, or by someone a block separates them from.
 */
@Service
public class MentionNotifier {

    public static final String CONSUMER = "notifications";
    /** At most this many people notified per message (mention spam). */
    static final int MAX_MENTIONS = 20;
    private static final Pattern MENTION = Pattern.compile("(?<![\\w@.])@([A-Za-z0-9_.]{2,32})");

    private final NotificationRepository repository;
    private final AccountService accounts;
    private final CommunityDirectory directory;
    private final RelationshipService relationships;
    private final Clock clock;

    public MentionNotifier(NotificationRepository repository, AccountService accounts, CommunityDirectory directory,
            RelationshipService relationships, Clock clock) {
        this.repository = repository;
        this.accounts = accounts;
        this.directory = directory;
        this.relationships = relationships;
        this.clock = clock;
    }

    /** @return the users notified by this delivery (empty for duplicates and non-mentions) */
    @Transactional
    public Set<UUID> apply(ChannelEventEnvelope event) {
        // Most events mention nobody: they have no effect, so they need no inbox row (no write at all).
        if (!"message.created".equals(event.type()) || !(event.payload().get("body") instanceof String body)) {
            return Set.of();
        }
        Set<String> usernames = mentionedUsernames(body);
        if (usernames.isEmpty()) {
            return Set.of();
        }
        Instant now = clock.instant();
        if (!repository.recordInInbox(CONSUMER, event.eventId(), now)) {
            return Set.of();
        }
        UUID messageId = UUID.fromString(String.valueOf(event.payload().get("messageId")));
        long seq = Long.parseLong(event.seq());
        Set<UUID> notified = new LinkedHashSet<>();
        for (UUID userId : accounts.idsByUsernames(usernames).values()) {
            if (userId.equals(event.actorId())
                    || !directory.canRead(userId, event.channelId())
                    || relationships.blockedEitherWay(userId, event.actorId())) {
                continue;
            }
            if (repository.insertMention(Uuids.v7(clock), userId, event.eventId(), event.channelId(), messageId, seq,
                    event.actorId(), now)) {
                notified.add(userId);
            }
        }
        return notified;
    }

    /** Distinct, lower-cased usernames after {@code @}; trailing dots are punctuation ("hi @bob."). */
    static Set<String> mentionedUsernames(String body) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = MENTION.matcher(body);
        while (matcher.find() && names.size() < MAX_MENTIONS) {
            String name = matcher.group(1).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
            if (name.length() >= 2) {
                names.add(name);
            }
        }
        return names;
    }
}
