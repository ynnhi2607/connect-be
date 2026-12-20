# ADR-0003: Server-side sessions in Redis instead of JWT in localStorage

- Status: accepted
- Date: 2026-12-15

## Context

The previous implementation hand-rolled HS256 JWTs (claims parsed with regular expressions), stored
them in `localStorage` and looked the user up in the database on every request. Tokens could not be
revoked before expiry and any XSS could exfiltrate them. The SPA is served from the same origin as the
API through Nginx.

## Decision

- Authentication state lives in a server-side session stored in Redis (Spring Session). The browser
  only holds an opaque `CONNECT_SESSION` cookie: `HttpOnly`, `SameSite=Lax`, `Secure` behind TLS.
- CSRF protection uses the double-submit cookie pattern: the SPA reads `XSRF-TOKEN` and sends it as
  `X-XSRF-TOKEN` on unsafe requests. The token rotates on login.
- Login changes the session id (fixation protection); logout invalidates the session server-side.
- Login failures return the same `invalid_credentials` problem for unknown emails and wrong passwords,
  and Spring's `DaoAuthenticationProvider` performs a dummy hash check to equalise timing.
- The same session will authenticate the WebSocket handshake (phase 2), together with an `Origin` allowlist.

## Consequences

- Sessions are revocable instantly (logout, future "sign out everywhere", membership revocation).
- Redis is now a hard dependency for authenticated requests; its outage is an outage of signed-in traffic.
  This is documented as the degraded mode until a fallback is justified.
- Session attributes are JDK-serialised with fully qualified class names; principals are kept small and
  serialisable. Moving a principal class to another package made existing sessions fail with HTTP 500
  (seen in development after the core/api split). Sessions are therefore read with a lenient
  serializer: an attribute that cannot be deserialized is dropped and logged, so affected users are
  signed out once instead of getting errors after a deploy. A JSON serializer with explicit type ids
  remains the candidate if rolling deploys need sessions to survive class changes.
- Cross-origin clients are not supported by default (`app.security.cors-allowed-origins` is empty).
