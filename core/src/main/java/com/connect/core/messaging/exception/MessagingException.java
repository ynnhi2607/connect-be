package com.connect.core.messaging.exception;

import com.connect.core.shared.error.DomainException;
import com.connect.core.shared.error.ErrorCategory;

public final class MessagingException extends DomainException {

    private MessagingException(ErrorCategory category, String code, String message) {
        super(category, code, message);
    }

    public static MessagingException emptyMessage() {
        return new MessagingException(ErrorCategory.VALIDATION, "message_empty", "A message cannot be empty.");
    }

    public static MessagingException messageTooLong(int max) {
        return new MessagingException(ErrorCategory.VALIDATION, "message_too_long",
                "A message can be at most " + max + " characters.");
    }

    /** The same Idempotency-Key was reused for a different request. */
    public static MessagingException idempotencyKeyReused() {
        return new MessagingException(ErrorCategory.CONFLICT, "idempotency_key_reused",
                "This Idempotency-Key was already used for a different request.");
    }

    public static MessagingException messageNotFound() {
        return new MessagingException(ErrorCategory.NOT_FOUND, "message_not_found", "Message not found.");
    }

    public static MessagingException messageDeleted() {
        return new MessagingException(ErrorCategory.CONFLICT, "message_deleted", "This message was deleted.");
    }

    public static MessagingException notMessageAuthor() {
        return new MessagingException(ErrorCategory.FORBIDDEN, "not_message_author",
                "Only the author can edit this message.");
    }

    public static MessagingException notEditable() {
        return new MessagingException(ErrorCategory.CONFLICT, "message_not_editable",
                "Call summaries cannot be edited.");
    }

    public static MessagingException cannotDeleteMessage() {
        return new MessagingException(ErrorCategory.FORBIDDEN, "cannot_delete_message",
                "Only the author or a moderator can delete this message.");
    }

    /** Optimistic concurrency: the client edited a version that is no longer current. */
    public static MessagingException versionConflict(int currentVersion) {
        return new MessagingException(ErrorCategory.CONFLICT, "version_conflict",
                "The message changed since you loaded it (current version " + currentVersion + ").");
    }

    public static MessagingException ifMatchRequired() {
        return new MessagingException(ErrorCategory.PRECONDITION_REQUIRED, "if_match_required",
                "Send the message version you are editing in the If-Match header.");
    }

    public static MessagingException invalidIfMatch() {
        return new MessagingException(ErrorCategory.VALIDATION, "invalid_if_match",
                "If-Match must be the message version, for example \"3\".");
    }

    public static MessagingException invalidEmoji() {
        return new MessagingException(ErrorCategory.VALIDATION, "invalid_emoji", "That is not a valid emoji.");
    }

    public static MessagingException tooManyReactions(int max) {
        return new MessagingException(ErrorCategory.CONFLICT, "too_many_reactions",
                "A message can have at most " + max + " different reactions.");
    }
}
