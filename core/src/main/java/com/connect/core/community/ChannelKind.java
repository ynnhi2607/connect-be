package com.connect.core.community;

/**
 * Channel kinds. Server text channels, and direct messages: {@code DM} (exactly two participants, one per
 * pair of users) and {@code GROUP_DM} (up to {@link DirectMessageService#MAX_GROUP_SIZE} participants).
 * Direct messages have no server; access comes from their participant list. Voice arrives in phase 5.
 */
public enum ChannelKind {
    TEXT,
    DM,
    GROUP_DM;

    public boolean isDirect() {
        return this != TEXT;
    }
}
