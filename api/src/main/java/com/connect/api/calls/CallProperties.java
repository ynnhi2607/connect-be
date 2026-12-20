package com.connect.api.calls;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * One-to-one calls (WebRTC, peer to peer; the server only relays signalling).
 *
 * @param ringTimeout    an unanswered call ends after this long
 * @param maxDuration    upper bound of a call's state in Redis (refreshed never; ends stale calls)
 * @param stunUrls       public STUN servers (address discovery only)
 * @param turnUrls       TURN relays for peers behind symmetric NATs; empty disables TURN
 * @param turnSecret     coturn {@code static-auth-secret}; credentials are derived per user (TURN REST)
 * @param credentialTtl  lifetime of derived TURN credentials
 * @param maxSignalBytes largest SDP/ICE payload relayed
 */
@ConfigurationProperties("app.calls")
public record CallProperties(
        @DefaultValue("30s") Duration ringTimeout,
        @DefaultValue("6h") Duration maxDuration,
        @DefaultValue("stun:stun.l.google.com:19302") List<String> stunUrls,
        @DefaultValue List<String> turnUrls,
        @DefaultValue("") String turnSecret,
        @DefaultValue("1h") Duration credentialTtl,
        @DefaultValue("24000") int maxSignalBytes) {

    public CallProperties {
        stunUrls = stunUrls == null ? List.of() : stunUrls.stream().filter(url -> !url.isBlank()).toList();
        turnUrls = turnUrls == null ? List.of() : turnUrls.stream().filter(url -> !url.isBlank()).toList();
    }

    public boolean turnEnabled() {
        return !turnUrls.isEmpty() && !turnSecret.isBlank();
    }
}
