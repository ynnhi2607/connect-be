package com.connect.api.messaging;

import com.connect.api.security.CurrentUser;
import com.connect.core.messaging.ChannelEventService;
import com.connect.core.messaging.dto.EventPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/channels/{channelId}")
@Tag(name = "Events")
class EventController {

    private final ChannelEventService events;

    EventController(ChannelEventService events) {
        this.events = events;
    }

    record Head(String head) {
    }

    @GetMapping("/events")
    @Operation(summary = "Catch up on channel events in ascending order",
            description = """
                    Returns events with after < seq <= through (through defaults to, and is capped at, the \
                    current head). Continue from `nextAfter` while `hasMore` is true. The range is \
                    immutable and contiguous: clients never skip a missing sequence.""")
    EventPage events(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId,
            @RequestParam(defaultValue = "0") @Min(0) long after,
            @RequestParam(required = false) @Min(0) Long through,
            @RequestParam(defaultValue = "200") @Min(1) @Max(ChannelEventService.MAX_PAGE) int limit) {
        return events.range(user.id(), channelId, after, through, limit);
    }

    @GetMapping("/head")
    @Operation(summary = "The committed event head; clients poll it (15-30 s with jitter) to detect lost events")
    Head head(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId) {
        return new Head(Long.toString(events.head(user.id(), channelId)));
    }
}
