package com.connect.api.realtime;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits of the realtime gateway. Every resource a client can make the server hold is bounded
 * independently: queued frames and bytes per socket, subscriptions per socket, sockets per user and
 * inbound frame size.
 */
@ConfigurationProperties("app.realtime")
public record RealtimeProperties(
        @DefaultValue("128") int maxQueuedFrames,
        @DefaultValue("262144") long maxQueuedBytes,
        @DefaultValue("50") int maxSubscriptionsPerConnection,
        @DefaultValue("8") int maxConnectionsPerUser,
        @DefaultValue("32768") int maxInboundFrameBytes,
        @DefaultValue("60s") Duration idleTimeout,
        @DefaultValue("10") int maxProtocolErrors,
        @DefaultValue("60s") Duration presenceTtl,
        @DefaultValue("20s") Duration presenceRefreshInterval,
        @DefaultValue("2s") Duration typingInterval,
        @DefaultValue("200") int maxWatched) {
}
