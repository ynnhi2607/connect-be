package com.connect.stream;

import java.util.UUID;

/**
 * Redis Pub/Sub channel names shared by the fan-out consumer (publisher) and the gateways
 * (subscribers). Pub/Sub is a volatile accelerator: messages can be lost or duplicated and clients
 * repair from the event log.
 */
public final class LiveChannels {

    /** One channel per chat channel: {@code relay:live:{channelId}}, carrying the event JSON. */
    public static final String LIVE_PREFIX = "relay:live:";
    public static final String LIVE_PATTERN = LIVE_PREFIX + "*";
    /** Gateway control messages (access revocations) broadcast to every node. */
    public static final String CONTROL = "relay:control";
    /** Per-user "refetch" hints ({@code {"topic":..., "userIds":[...]}}), ephemeral. */
    public static final String HINTS = "relay:hints";
    /** "A server channel has a new message": {@code {"serverId","channelId"}}, to sockets watching the server. */
    public static final String ACTIVITY = "relay:activity";
    /** Presence transitions {@code {"userId","status"}}. */
    public static final String PRESENCE = "relay:presence";
    /** Typing indicators {@code {"channelId","userId","displayName"}}. */
    public static final String TYPING = "relay:typing";
    /** Call signalling {@code {"userId","connectionId","exceptConnectionId","frame"}} to specific sockets. */
    public static final String CALLS = "relay:calls";

    private LiveChannels() {
    }

    public static String live(UUID channelId) {
        return LIVE_PREFIX + channelId;
    }
}
