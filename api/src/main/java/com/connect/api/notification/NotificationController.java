package com.connect.api.notification;

import com.connect.api.security.CurrentUser;
import com.connect.core.notification.NotificationService;
import com.connect.core.notification.ReadStateService;
import com.connect.core.notification.dto.NotificationPage;
import com.connect.core.notification.dto.ReadStateView;
import com.connect.core.notification.dto.UnreadView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Read state and notifications")
class NotificationController {

    private final ReadStateService readStates;
    private final NotificationService notifications;

    NotificationController(ReadStateService readStates, NotificationService notifications) {
        this.readStates = readStates;
        this.notifications = notifications;
    }

    /** @param lastReadSeq decimal string, like every sequence in the API */
    record ReadStateUpdate(@NotNull @Pattern(regexp = "\\d{1,18}") String lastReadSeq) {
    }

    @GetMapping("/me/unread")
    @Operation(summary = "Channels and direct messages with unread messages or mentions")
    List<UnreadView> unread(@AuthenticationPrincipal CurrentUser user) {
        return readStates.unread(user.id());
    }

    @PutMapping("/channels/{channelId}/read-state")
    @Operation(summary = """
            Mark a channel read up to a sequence. Only moves forward and is capped at the channel head; \
            the response is the resulting position""")
    ReadStateView markRead(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @Valid @RequestBody ReadStateUpdate body) {
        return readStates.markRead(user.id(), channelId, Long.parseLong(body.lastReadSeq()));
    }

    @GetMapping("/me/notifications")
    @Operation(summary = "Mentions of the caller, newest first (keyset pagination with before)")
    NotificationPage notifications(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID before,
            @RequestParam(defaultValue = "20") @Min(1) @Max(NotificationService.MAX_PAGE) int limit) {
        return notifications.page(user.id(), before, limit);
    }

    @PostMapping("/me/notifications/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark every notification read")
    void markAllRead(@AuthenticationPrincipal CurrentUser user) {
        notifications.markAllRead(user.id());
    }
}
