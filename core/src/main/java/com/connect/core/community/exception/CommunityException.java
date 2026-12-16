package com.connect.core.community.exception;

import com.connect.core.shared.error.DomainException;
import com.connect.core.shared.error.ErrorCategory;

public final class CommunityException extends DomainException {

    private CommunityException(ErrorCategory category, String code, String message) {
        super(category, code, message);
    }

    /**
     * Also used when the caller is not a member, so outsiders cannot probe which servers exist.
     */
    public static CommunityException serverNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "server_not_found", "Server not found.");
    }

    public static CommunityException channelNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "channel_not_found", "Channel not found.");
    }

    public static CommunityException memberNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "member_not_found", "Member not found.");
    }

    public static CommunityException insufficientRole() {
        return new CommunityException(ErrorCategory.FORBIDDEN, "insufficient_role",
                "Your role in this server does not allow this action.");
    }

    public static CommunityException invalidChannelName() {
        return new CommunityException(ErrorCategory.VALIDATION, "invalid_channel_name",
                "Channel names may only contain letters, numbers, dashes and underscores.");
    }

    public static CommunityException channelNameTaken() {
        return new CommunityException(ErrorCategory.CONFLICT, "channel_name_taken",
                "A channel with this name already exists in the server.");
    }

    public static CommunityException lastChannel() {
        return new CommunityException(ErrorCategory.CONFLICT, "last_channel",
                "A server must keep at least one channel.");
    }

    public static CommunityException ownerCannotLeave() {
        return new CommunityException(ErrorCategory.CONFLICT, "owner_cannot_leave",
                "The owner cannot leave the server. Delete it instead.");
    }

    public static CommunityException cannotChangeOwnerRole() {
        return new CommunityException(ErrorCategory.CONFLICT, "cannot_change_owner_role",
                "The owner's role cannot be changed.");
    }

    public static CommunityException cannotRemoveSelf() {
        return new CommunityException(ErrorCategory.CONFLICT, "cannot_remove_self",
                "Use leave instead of removing yourself.");
    }

    /** Unknown, revoked, expired and exhausted invites are indistinguishable to the caller. */
    public static CommunityException inviteInvalid() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "invite_invalid",
                "This invite is invalid or has expired.");
    }

    public static CommunityException inviteNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "invite_not_found", "Invite not found.");
    }
}
