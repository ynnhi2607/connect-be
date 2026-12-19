package com.connect.core.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Unread state of one channel the caller can read. Only channels with something unread are listed.
 *
 * @param unreadCount  messages by others after the read position, capped at {@value #CAP}
 *                     (clients show "99+")
 * @param mentionCount unread mentions of the caller in this channel
 */
public record UnreadView(
        UUID channelId,
        @Schema(types = {"string", "null"}, format = "uuid", description = "Null for direct messages")
        UUID serverId,
        String lastReadSeq,
        int unreadCount,
        int mentionCount) {

    public static final int CAP = 100;
}
