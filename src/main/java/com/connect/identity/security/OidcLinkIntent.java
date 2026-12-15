package com.connect.identity.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A short-lived, single-use marker stored in the (already authenticated) session before the browser
 * is sent to the provider, telling the OIDC callback to link instead of sign in. Because it lives in
 * the server-side session, a third party cannot plant it in a victim's login flow.
 */
record OidcLinkIntent(UUID userId, String provider, Instant expiresAt) implements Serializable {

    static final Duration TTL = Duration.ofMinutes(5);
    private static final String SESSION_KEY = OidcLinkIntent.class.getName();
    static final String REQUEST_FLAG = OidcLinkIntent.class.getName() + ".active";

    static void store(HttpSession session, UUID userId, String provider, Clock clock) {
        session.setAttribute(SESSION_KEY, new OidcLinkIntent(userId, provider, clock.instant().plus(TTL)));
    }

    /** Removes the intent (single use) and returns it if it is still valid for this provider. */
    static Optional<OidcLinkIntent> consume(HttpServletRequest request, String provider, Clock clock) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(SESSION_KEY) instanceof OidcLinkIntent intent)) {
            return Optional.empty();
        }
        session.removeAttribute(SESSION_KEY);
        request.setAttribute(REQUEST_FLAG, Boolean.TRUE);
        boolean valid = intent.provider().equals(provider) && clock.instant().isBefore(intent.expiresAt());
        return valid ? Optional.of(intent) : Optional.empty();
    }

    static boolean wasActive(HttpServletRequest request) {
        return Boolean.TRUE.equals(request.getAttribute(REQUEST_FLAG));
    }
}
