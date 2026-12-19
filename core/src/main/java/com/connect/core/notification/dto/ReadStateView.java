package com.connect.core.notification.dto;

import java.util.UUID;

/** The caller's read position in a channel after an update (never behind what was stored before). */
public record ReadStateView(UUID channelId, String lastReadSeq) {
}
