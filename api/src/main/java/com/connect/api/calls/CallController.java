package com.connect.api.calls;

import com.connect.api.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Calls are signalled over the WebSocket (see contracts/asyncapi.yaml); only ICE servers are REST. */
@RestController
@RequestMapping("/api/v1/calls")
@Tag(name = "Calls")
class CallController {

    private final IceServers iceServers;

    CallController(IceServers iceServers) {
        this.iceServers = iceServers;
    }

    @GetMapping("/ice-servers")
    @Operation(summary = "STUN/TURN servers for RTCPeerConnection; TURN credentials are short-lived and per user")
    IceServers.IceConfiguration iceServers(@AuthenticationPrincipal CurrentUser user) {
        return iceServers.forUser(user.id());
    }
}
