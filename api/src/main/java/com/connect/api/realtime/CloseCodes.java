package com.connect.api.realtime;

import org.springframework.web.socket.CloseStatus;

/** Application close codes (4000-4999 are reserved for applications by RFC 6455). */
final class CloseCodes {

    /** The client fell behind or missed durable events: reload a snapshot, then reconnect. */
    static final CloseStatus RESYNC_REQUIRED = new CloseStatus(4009, "resync_required");
    /** The user already has the maximum number of open sockets. */
    static final CloseStatus TOO_MANY_CONNECTIONS = new CloseStatus(4008, "too_many_connections");
    /** The HTTP session ended (logout); the client must authenticate again. */
    static final CloseStatus SESSION_ENDED = new CloseStatus(4001, "session_ended");
    /** No traffic (not even pings) within the idle timeout. */
    static final CloseStatus IDLE = new CloseStatus(4002, "idle_timeout");

    private CloseCodes() {
    }
}
