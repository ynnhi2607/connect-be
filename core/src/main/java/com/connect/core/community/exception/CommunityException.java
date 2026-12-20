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
                "A server must keep at least one text channel.");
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

    /** A block exists between the two people in a 1:1 direct message; it stays readable. */
    public static CommunityException directMessageBlocked() {
        return new CommunityException(ErrorCategory.FORBIDDEN, "dm_blocked",
                "You cannot send messages in this conversation.");
    }

    /** Neither friends nor sharing a server, or a block exists. Generic on purpose. */
    public static CommunityException directMessageNotAllowed() {
        return new CommunityException(ErrorCategory.FORBIDDEN, "dm_not_allowed",
                "You cannot start a conversation with this user.");
    }

    public static CommunityException userNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "user_not_found", "User not found.");
    }

    public static CommunityException cannotTargetSelf() {
        return new CommunityException(ErrorCategory.VALIDATION, "cannot_target_self",
                "You cannot start a conversation with yourself.");
    }

    public static CommunityException notFriends() {
        return new CommunityException(ErrorCategory.FORBIDDEN, "not_friends",
                "You can only add friends to a group conversation.");
    }

    public static CommunityException groupSize(int min, int max) {
        return new CommunityException(ErrorCategory.VALIDATION, "group_size",
                "A group conversation has " + min + " to " + max + " people including you.");
    }

    public static CommunityException groupFull(int max) {
        return new CommunityException(ErrorCategory.CONFLICT, "group_full",
                "A group conversation holds at most " + max + " people.");
    }

    public static CommunityException notAGroup() {
        return new CommunityException(ErrorCategory.CONFLICT, "not_a_group",
                "Only group conversations have members to add, remove or a name.");
    }

    public static CommunityException invalidChannelKind() {
        return new CommunityException(ErrorCategory.VALIDATION, "invalid_channel_kind",
                "A server channel is either TEXT or VOICE.");
    }

    /** Messages go to text channels and conversations, not voice channels. */
    public static CommunityException notATextChannel() {
        return new CommunityException(ErrorCategory.CONFLICT, "not_a_text_channel",
                "Messages can only be sent to text channels.");
    }

    public static CommunityException notAVoiceChannel() {
        return new CommunityException(ErrorCategory.CONFLICT, "not_a_voice_channel", "This is not a voice channel.");
    }

    public static CommunityException notADirectConversation() {
        return new CommunityException(ErrorCategory.CONFLICT, "not_a_direct_conversation",
                "Calls are only possible in one-to-one conversations.");
    }

    public static CommunityException notGroupOwner() {
        return new CommunityException(ErrorCategory.FORBIDDEN, "not_group_owner",
                "Only the group owner can remove people.");
    }

    public static CommunityException inviteNotFound() {
        return new CommunityException(ErrorCategory.NOT_FOUND, "invite_not_found", "Invite not found.");
    }
}
