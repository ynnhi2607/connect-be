package com.connect.core.messaging;

import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.messaging.dto.MessageView;
import com.connect.core.messaging.dto.ReactionSummary;
import com.connect.core.messaging.model.MessageRow;
import com.connect.core.messaging.repository.ReactionRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Builds client views of messages: author names from identity, reactions relative to the viewer. */
@Component
class MessageViews {

    private static final String UNKNOWN_USER = "Deleted user";

    private final AccountService accounts;
    private final ReactionRepository reactions;

    MessageViews(AccountService accounts, ReactionRepository reactions) {
        this.accounts = accounts;
        this.reactions = reactions;
    }

    String displayName(UUID userId) {
        UserSummary user = accounts.summaries(List.of(userId)).get(userId);
        return user == null ? UNKNOWN_USER : user.displayName();
    }

    /**
     * View of a message created in this transaction: the author name is already known and there are no
     * reactions yet, so nothing is read back from the database.
     */
    MessageView created(MessageRow row, String authorName) {
        return new MessageView(row.id(), row.channelId(), Long.toString(row.seq()), row.authorId(), authorName,
                row.body(), row.version(), row.createdAt(), row.editedAt(), row.isDeleted(), List.of(),
                row.isCall() ? "CALL" : "TEXT", row.call());
    }

    MessageView of(MessageRow row, UUID viewerId) {
        return of(List.of(row), viewerId).getFirst();
    }

    List<MessageView> of(List<MessageRow> rows, UUID viewerId) {
        Map<UUID, UserSummary> authors = accounts.summaries(rows.stream().map(MessageRow::authorId).distinct().toList());
        Map<UUID, List<ReactionSummary>> reactionsById =
                reactions.summaries(rows.stream().map(MessageRow::id).toList(), viewerId);
        return rows.stream().map(row -> {
            UserSummary author = authors.get(row.authorId());
            return new MessageView(row.id(), row.channelId(), Long.toString(row.seq()), row.authorId(),
                    author == null ? UNKNOWN_USER : author.displayName(), row.body(), row.version(), row.createdAt(),
                    row.editedAt(), row.isDeleted(), reactionsById.getOrDefault(row.id(), List.of()),
                    row.isCall() ? "CALL" : "TEXT", row.call());
        }).toList();
    }
}
