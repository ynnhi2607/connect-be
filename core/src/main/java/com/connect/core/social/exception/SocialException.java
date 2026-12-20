package com.connect.core.social.exception;

import com.connect.core.shared.error.DomainException;
import com.connect.core.shared.error.ErrorCategory;

public final class SocialException extends DomainException {

    private SocialException(ErrorCategory category, String code, String message) {
        super(category, code, message);
    }

    public static SocialException userNotFound() {
        return new SocialException(ErrorCategory.NOT_FOUND, "user_not_found", "No user with this username.");
    }

    public static SocialException cannotTargetSelf() {
        return new SocialException(ErrorCategory.VALIDATION, "cannot_target_self", "You cannot do this to yourself.");
    }

    /** The caller blocked the target; they must unblock first. */
    public static SocialException youBlockedThisUser() {
        return new SocialException(ErrorCategory.CONFLICT, "user_blocked", "Unblock this user first.");
    }

    /**
     * The target blocked the caller. Deliberately generic, so a block cannot be detected by probing.
     */
    public static SocialException requestNotAllowed() {
        return new SocialException(ErrorCategory.FORBIDDEN, "friend_request_not_allowed",
                "This friend request could not be sent.");
    }
}
