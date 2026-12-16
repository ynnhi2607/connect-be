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
}
