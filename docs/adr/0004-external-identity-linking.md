# ADR-0004: Google sign-in through OIDC and the account linking policy

- Status: accepted
- Date: 2026-12-15

## Context

Users want "Continue with Google". The main risks are account takeover through email-based matching and
leaking provider tokens to the browser.

## Decision

- The backend is the OAuth client (backend-for-frontend): Spring Security runs the OpenID Connect
  authorization-code flow and validates the ID token (signature, issuer, audience, expiry, `nonce`) and
  `state`. Provider tokens never reach the browser; the result is the same session cookie as a password login.
- External identities live in `user_identities (provider, subject)` and are matched **only by the
  provider's `sub` claim**, never by email. Changing the email at Google does not change the account.
- A first-time Google login creates an account only if `email_verified` is true.
- If an account with that email already exists, we **do not merge automatically**. The login fails with
  `account_exists_link_required`; the owner signs in with their password and links Google from settings.
- Linking is initiated by an authenticated, CSRF-protected request that stores a single-use, five-minute
  intent in the server-side session; the next OIDC callback in that session links instead of signing in.
- An identity cannot be unlinked if it is the account's only sign-in method.
- Error codes shown to the browser are an allowlist; anything else becomes `external_login_failed`.

## Consequences

- Someone controlling a Google account with a victim's email (for example an unverified or recycled address)
  cannot take over an existing password account.
- Users who registered with a password must take one extra step to use Google.
- The flow is tested end to end against `mock-oauth2-server` running in a container, including unverified
  emails, collisions, linking, identities owned by another user and unlink protection.
