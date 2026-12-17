package com.connect.api.security;

/** Published when a user logs out, so sockets opened with that session can be closed. */
public record HttpSessionEnded(String sessionId) {
}
