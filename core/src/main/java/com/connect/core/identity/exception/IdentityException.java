package com.connect.core.identity.exception;

import com.connect.core.identity.AccountService;
import com.connect.core.identity.AvatarService;
import com.connect.core.shared.error.DomainException;
import com.connect.core.shared.error.ErrorCategory;

public final class IdentityException extends DomainException {

    private IdentityException(ErrorCategory category, String code, String message) {
        super(category, code, message);
    }

    public static IdentityException emailTaken() {
        return new IdentityException(ErrorCategory.CONFLICT, "email_taken",
                "An account with this email already exists.");
    }

    public static IdentityException passwordTooLong() {
        return new IdentityException(ErrorCategory.VALIDATION, "password_too_long",
                "Password must be at most " + AccountService.PASSWORD_MAX_BYTES + " bytes when UTF-8 encoded.");
    }

    public static IdentityException emailNotVerified() {
        return new IdentityException(ErrorCategory.FORBIDDEN, "email_not_verified",
                "The identity provider has not verified this email address.");
    }

    /**
     * An account with the same email exists but is not linked. We never merge automatically: the owner
     * must sign in with their existing method and link the provider explicitly (see ADR-0004).
     */
    public static IdentityException linkRequired() {
        return new IdentityException(ErrorCategory.CONFLICT, "account_exists_link_required",
                "An account with this email already exists. Sign in with your password, then link this provider.");
    }

    public static IdentityException linkedToAnotherUser() {
        return new IdentityException(ErrorCategory.CONFLICT, "identity_linked_to_other_user",
                "This external account is already linked to a different user.");
    }

    public static IdentityException providerAlreadyLinked() {
        return new IdentityException(ErrorCategory.CONFLICT, "provider_already_linked",
                "Another account from this provider is already linked.");
    }

    public static IdentityException notLinked() {
        return new IdentityException(ErrorCategory.NOT_FOUND, "identity_not_linked",
                "No identity from this provider is linked.");
    }

    public static IdentityException lastSignInMethod() {
        return new IdentityException(ErrorCategory.CONFLICT, "last_sign_in_method",
                "This is your only way to sign in. Set a password before unlinking it.");
    }

    public static IdentityException invalidAvatar() {
        return new IdentityException(ErrorCategory.VALIDATION, "invalid_avatar",
                "Profile pictures must be PNG, JPEG or WebP images.");
    }

    public static IdentityException avatarTooLarge() {
        return new IdentityException(ErrorCategory.VALIDATION, "avatar_too_large",
                "Profile pictures must be at most " + AvatarService.MAX_BYTES / 1024 + " KB.");
    }

    public static IdentityException invalidUsername() {
        return new IdentityException(ErrorCategory.VALIDATION, "invalid_username",
                "Usernames are 2-32 characters: lowercase letters, numbers, underscores and dots.");
    }

    public static IdentityException usernameTaken() {
        return new IdentityException(ErrorCategory.CONFLICT, "username_taken", "This username is already taken.");
    }

    public static IdentityException userNotFound() {
        return new IdentityException(ErrorCategory.UNAUTHENTICATED, "unauthenticated",
                "The signed-in account no longer exists.");
    }
}
