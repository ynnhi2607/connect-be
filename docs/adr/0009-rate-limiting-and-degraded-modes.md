# ADR-0009: Rate limiting, Redis outages and revocation hardening

- Status: accepted
- Date: 2026-12-20

## Context

Writes must be protected from floods (one user, one hot channel, password guessing from one address)
without punishing legitimate retries. Redis now carries sessions, presence, fan-out and limits, so its
failure modes must be explicit. Revocations are pushed through Redis Pub/Sub, which can drop messages.

## Decision

- **Token buckets in Redis.** One Lua script refills, checks and takes a token atomically using Redis's
  own `TIME`, so nodes with skewed clocks agree. Buckets expire once they would be full again.
  Policies (`app.rate-limit.policies`): per user for sends, mutations and social actions; per channel
  for sends (a hot channel is protected from many writers); per client IP for login and registration.
- **Declared on handlers** with `@RateLimited` and charged by an interceptor before any database work.
  The answer is 429 with `Retry-After` (seconds) and `code: rate_limited`.
- **Retries are free.** A request whose `Idempotency-Key` already committed is not charged, so a client
  retrying after a timeout gets its stored result instead of a 429.
- **Degraded limiter.** If Redis fails, each node uses local in-memory buckets at half the configured
  rate. Failing closed would block every write during an outage; failing open would drop abuse
  protection exactly when the system is weakest. With N nodes the cluster allows up to N/2 times the
  policy while degraded; that is the accepted trade-off.
- **Redis outages fail fast.** Command and connect timeouts are 2 s (Lettuce's default would block for
  60 s). Because sessions live in Redis, authenticated requests cannot be served during an outage; a
  filter outside the session filter turns Redis failures into 503 `service_unavailable` with
  `Retry-After`. Durable writes go to PostgreSQL and the outbox, so nothing is lost: once Redis is back
  the relay drains the outbox and clients catch up from the log.
- **Client address.** The backend takes the first `X-Forwarded-For` entry; the edge proxy therefore
  overwrites the header with the connection address instead of appending to a client-supplied value.
- **Revocation audit.** Besides the immediate `relay:control` broadcast, every gateway re-checks all its
  live subscriptions and watched servers against the database every 30 s (one query per 1,000
  subscriptions) and closes those that lost access. A lost broadcast therefore leaves a stale
  subscription for at most one interval.

## Consequences

- Clients must honour `Retry-After`; the web client resends a message automatically (same idempotency
  key) up to three times before showing Retry.
- A Redis outage is a full outage for signed-in users (by design of server-side sessions), but a short,
  explicit one: fast 503s, no lost writes, automatic recovery.
- Events delivered before a revocation was detected cannot be recalled; the bound is the audit
  interval if the broadcast was lost, otherwise the time to commit and broadcast.
