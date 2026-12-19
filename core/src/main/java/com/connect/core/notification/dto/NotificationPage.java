package com.connect.core.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Newest first. Pass {@code nextBefore} as {@code before} to load older ones while {@code hasMore}. */
public record NotificationPage(
        List<NotificationView> notifications,
        boolean hasMore,
        @Schema(types = {"string", "null"}, format = "uuid", description = "Cursor for the next page")
        String nextBefore,
        int unreadCount) {
}
