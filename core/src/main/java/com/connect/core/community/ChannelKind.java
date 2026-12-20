package com.connect.core.community;

/**
 * Channel kinds. Server text and voice channels (voice media runs through the SFU, phase 5b), and direct
 * messages: {@code DM} (exactly two participants, one per
 * pair of users) and {@code GROUP_DM} (up to {@link DirectMessageService#MAX_GROUP_SIZE} participants).
 */
public enum ChannelKind {
    TEXT,
    VOICE,
    DM,
    GROUP_DM;

    public boolean isDirect() {
        return this == DM || this == GROUP_DM;
    }
}
