package com.connect.api.voice;

import com.connect.api.ratelimit.RateLimited;
import com.connect.api.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Voice")
class VoiceController {

    private final VoiceService voice;

    VoiceController(VoiceService voice) {
        this.voice = voice;
    }

    @PostMapping("/channels/{channelId}/voice/token")
    @RateLimited("voice-join")
    @Operation(summary = """
            A short-lived LiveKit token for a voice channel of a server the caller belongs to. Connect to \
            url with it; 503 voice_unavailable if voice is not configured""")
    VoiceService.VoiceJoin join(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID channelId) {
        return voice.join(user.id(), channelId);
    }

    @GetMapping("/servers/{serverId}/voice-states")
    @Operation(summary = "Who is in each voice channel of the server (occupied channels only)")
    List<VoiceService.VoiceState> states(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID serverId) {
        return voice.states(user.id(), serverId);
    }
}
