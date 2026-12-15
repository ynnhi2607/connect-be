package com.connect.core.community;

/** Server roles, ordered from most to least privileged. */
public enum ServerRole {
    OWNER,
    MODERATOR,
    MEMBER;

    /** Owners and moderators manage channels and invites. */
    public boolean canModerate() {
        return this == OWNER || this == MODERATOR;
    }

    /** Whether a member with this role may act on (e.g. remove) a member with {@code other}. */
    public boolean outranks(ServerRole other) {
        return ordinal() < other.ordinal();
    }
}
