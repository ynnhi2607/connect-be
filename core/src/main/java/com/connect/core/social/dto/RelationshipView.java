package com.connect.core.social.dto;

import com.connect.core.identity.dto.UserSummary;
import java.time.Instant;

/**
 * The caller's relationship with one other user.
 *
 * @param since when the friendship, request or block started
 */
public record RelationshipView(UserSummary user, RelationshipType type, Instant since) {

    public enum RelationshipType {
        FRIEND,
        /** They sent the caller a friend request. */
        INCOMING,
        /** The caller sent them a friend request. */
        OUTGOING,
        /** The caller blocked them (blocks by others are never revealed). */
        BLOCKED
    }
}
