# Connect

**A Discord-style community chat, built end to end and running in production.**
Servers and channels, friends and direct messages, live presence, voice rooms with screen sharing and
1:1 video calls, on a single 1 GB cloud VM.

**[Live demo → connect-nanest.duckdns.org](https://connect-nanest.duckdns.org)** ·
[Frontend](https://github.com/ynnhi2607/connect) ·
Backend (this repo) ·
[Deployment](https://github.com/ynnhi2607/connect-deploy)

<!--
  Demo media: record a ~60 s screen capture (two browsers side by side: a message arriving live,
  a reaction, joining a voice room, a 1:1 video call), save it as docs/images/demo.gif and
  replace this comment with: ![Connect demo](docs/images/demo.gif)
-->

## What it does

- **Communities**: create servers with text and voice channels, roles (owner, moderator, member) and
  invite links; invite friends straight from the server, the link arrives in their DMs as a join card.
- **Messaging**: live delivery over WebSocket, edits, deletes, reactions, @mentions with an inbox,
  unread badges, typing indicators, and no lost or duplicated messages across reconnects.
- **People**: usernames, friend requests, blocks, 1:1 and group DMs, online presence, profile pictures.
- **Voice and video**: voice channels with screen sharing through a LiveKit SFU, and peer-to-peer
  1:1 voice/video calls relayed through our own TURN server when needed.
- **Accounts**: email/password or Google sign-in, account linking, light and dark themes.

## Architecture

```mermaid
flowchart LR
  B[Browser<br/>React 19 SPA] -->|HTTPS + WSS| N[Nginx edge<br/>TLS]
  N --> FE[Frontend<br/>static Nginx]
  N --> API[Spring Boot API<br/>REST + WebSocket gateway]
  API --> PG[(PostgreSQL 18<br/>source of truth, outbox)]
  API --> RD[(Redis 8<br/>sessions, presence, rate limits,<br/>pub/sub fan-out)]
  PG -. outbox relay .-> API
  B <-->|WebRTC media| B2[Other browser]
  B2 -. relayed when P2P fails .- T[coturn TURN]
  B <-->|voice rooms| LK[LiveKit Cloud SFU]
  API -->|signs room tokens,<br/>removes revoked members| LK
```

The **full profile** (local and CI) adds Kafka and runs two gateway nodes plus a worker behind a load
balancer; production runs the **lite profile** of the same code on one VM (see below).

## Engineering highlights

Each point links to the decision record or the test that proves it.

- **Exactly-once effects on an at-least-once pipeline**: every message is written with its event and an
  outbox row in one transaction; a leader-elected relay publishes to Kafka, consumers deduplicate
  through an inbox. Proven with the broker paused, the relay crashing after the ack and consumers crashing
  before the offset commit (`KafkaStreamTests` T07–T10, [ADR-0006](docs/adr/0006-outbox-kafka-fanout.md)).
- **Gap-free ordering under concurrency**: 100 parallel writers through two app instances get sequence
  numbers 1..100 with no gaps or duplicates; 50 retries of one command create one message
  (`ConcurrentSendTests` T01–T02, idempotency keys, `If-Match` optimistic concurrency for edits).
- **Realtime that survives disconnects**: clients catch up from the event log after a reconnect, and a lost
  pub/sub frame is detected through the channel head and repaired (`RealtimeGatewayTests` T11/T17,
  `LiteStreamTests` T12, [ADR-0005](docs/adr/0005-realtime-gateway.md)).
- **Degrades instead of failing**: distributed token-bucket rate limits in Redis (Lua), local buckets at
  half rate when Redis is down, fast 503 + `Retry-After` while durable writes wait in the outbox
  (`RateLimitTests`, `RedisOutageTests` T15, [ADR-0009](docs/adr/0009-rate-limiting-and-degraded-modes.md)).
- **Access revocation that sticks**: removing a member closes their live subscriptions, voice session and
  LiveKit participant at once, with a periodic audit as a safety net (`RevocationTests` T14,
  `VoiceChannelTests`, [ADR-0011](docs/adr/0011-voice-channels-livekit.md)).
- **Security by default**: server-side sessions in HttpOnly cookies (no tokens in browser storage), CSRF on
  every unsafe request, Google OIDC through the backend (BFF), outsiders get 404 so existence never leaks,
  uploaded images verified by content and served with `nosniff` ([ADR-0003](docs/adr/0003-session-cookies.md),
  [ADR-0004](docs/adr/0004-external-identity-linking.md)).
- **Contract-first and tested on real infrastructure**: the OpenAPI contract is generated and checked in
  CI, the frontend generates its types from it; integration tests run against real PostgreSQL, Redis,
  Kafka, LiveKit and an OIDC provider in containers; module boundaries are verified by Spring Modulith.
- **Shipped and operated**: Docker images per repo, CI on every PR, a manual production CD, a scripted
  MySQL → PostgreSQL cutover with a runbook, nightly database backups on a systemd timer.

The project is planned and tracked in phases: [docs/roadmap.md](docs/roadmap.md).

## Stack

Java 21 · Spring Boot 4.2 · Spring Security 7 (sessions + OIDC) · Spring Session Redis ·
Spring Data JPA · PostgreSQL 18 · Flyway · Apache Kafka 4 (Spring Kafka) · Redis Pub/Sub ·
Spring Modulith · springdoc-openapi · JUnit 5 · Testcontainers

## How an event travels

```mermaid
flowchart LR
  C[Client] -->|POST /messages| A[API node]
  A -->|one transaction: message, event, outbox row, NOTIFY| P[(PostgreSQL)]
  P -->|LISTEN / scan by id| R[Outbox relay<br/>leader via advisory lock]
  R -->|key = channelId| K[(Kafka<br/>relay.channel-events.v1)]
  K --> F[relay-fanout group]
  K --> X[relay-activity group<br/>+ consumer inbox]
  F -->|relay:live:channelId| D[(Redis Pub/Sub)]
  D --> G1[Gateway node A] --> W1[WebSockets]
  D --> G2[Gateway node B] --> W2[WebSockets]
  W1 -. missed something? .-> E[GET /events, /head]
  E -. catch-up from the log .-> P
```

PostgreSQL is the source of truth; Kafka is the durable transport; Redis is a best-effort accelerator.
Production (one 1 GB VM) runs the **lite** profile: the relay hands events to the same consumers
in-process instead of Kafka ([ADR-0006](docs/adr/0006-outbox-kafka-fanout.md)).

## Run locally

Requirements: JDK 21 and Docker.

```bash
./gradlew bootRun
```

`bootRun` starts PostgreSQL and Redis from [compose.yaml](compose.yaml) and connects to them
automatically. The API listens on `http://localhost:8080`, Swagger UI on
`http://localhost:8080/swagger-ui.html`.

### Full profile: two nodes and Kafka

```bash
docker compose -f compose.full.yaml up --build
```

Two gateway nodes behind an Nginx load balancer on `http://localhost:8080`, one worker (relay and
consumer groups), Kafka, PostgreSQL and Redis. Run the frontend with `npm run dev`, open two browsers
and chat: sockets land on different nodes and still receive every event. Fault lab:
`docker compose -f compose.full.yaml pause kafka` (sends still succeed, the outbox grows), then
`unpause kafka` (it drains in order).

### Voice channels (optional)

`compose.yaml` also starts LiveKit in dev mode on ports 7880-7882. Add its fixed dev key pair to your
`.env` (see `.env.example`):

```bash
LIVEKIT_API_KEY=devkey
LIVEKIT_API_SECRET=secret
```

Without them voice is disabled (joining a voice channel answers 503 `voice_unavailable`).

### Google sign-in (optional)

1. In Google Cloud Console create an OAuth client of type *Web application*.
2. Authorized redirect URIs: `http://localhost:5173/login/oauth2/code/google` (through the Vite proxy)
   and, for production, `https://<your-domain>/login/oauth2/code/google`.
3. `cp .env.example .env` and fill `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET`
   (`SPRING_PROFILES_ACTIVE=google` is already set there). `./gradlew bootRun` loads `.env`
   automatically; variables exported in the shell take precedence.

`.env` is git-ignored and never copied into images. Never commit these values.

## Test

```bash
./gradlew build
```

Runs everything against real PostgreSQL, Redis, Kafka and an OIDC provider in containers (Docker required):

| Suite | What it proves |
|---|---|
| `PasswordAuthTests` | Registration, login, logout invalidation, CSRF enforcement and rotation, generic credential errors, validation problems |
| `ConcurrentRegistrationTests` | 12 simultaneous registrations for one email → exactly one account, 11 conflicts |
| `GoogleSignInTests` | Full OIDC code flow: sign-up, sign-in by `sub`, unverified email, no silent merge, explicit linking, unlink protection |
| `ServerAndChannelTests`, `MembershipTests` | Ownership, roles, channel rules; outsiders get 404 so existence does not leak |
| `InviteTests` | Invite preview/join/revoke; **T06**: 12 users race for 3 uses → exactly 3 joins |
| `ConcurrentSendTests` | Through **two app instances**: **T01** 100 writers → seq 1..100, no gaps or duplicates; **T02** 50 parallel retries of one command → one message, identical replies; **T05** 10 edits of one version → exactly one wins; **T06** reaction storm → event-log replay equals the table |
| `RealtimeGatewayTests` | WebSocket handshake (session + Origin), live events, **T11** reconnect catch-up, **T17** subscribe during writes leaves no gap, revocation, logout |
| `ClientConnectionTests` | **T13** a stalled socket is closed for resync while producers never block and healthy sockets get everything |
| `KafkaStreamTests` | Full profile on a real broker: **T07** broker paused → sends still commit, outbox grows, drains in order after recovery; **T08** relay crash after the broker ack → duplicate on Kafka, single effect; **T09** consumer crash before the offset commit → redelivery is a no-op (inbox); **T10** subscribers on two nodes both receive the event |
| `RelationshipTests` | Usernames (generation, change, conflicts), requests, accept, decline, cancel, block privacy; 10 pairs sending crossing requests at once → exactly one friendship each |
| `DirectMessageTests` | One conversation per pair (12 concurrent opens), friends-or-shared-server rule, outsiders get 404, a block makes the DM read-only, groups of friends, owner hand-over, removal closes live subscriptions, live hints |
| `UnreadAndMentionTests` | Unread counts from the log (not history before joining, not own messages), monotonic read position capped at the head, DM unread, mentions only for readers (no self, no outsiders), redelivery notifies once, mark all read |
| `PresenceTypingActivityTests` | Friends see online/offline transitions, a second tab keeps you online, strangers are filtered from watch lists, typing reaches others only and is throttled, server activity only to members watching |
| `RateLimitTests`, `RateLimiterTests` | Per-user burst then 429 with Retry-After, retries with a committed key are free, a hot channel is limited across writers, login throttled per address, degraded local buckets at half rate when Redis fails |
| `RevocationTests` | **T14**: outsiders denied history/events/head/subscribe, a demoted moderator loses moderation at once, a stale subscription is closed by the audit even when the revocation broadcast was lost |
| `RedisOutageTests` | **T15**: Redis paused → fast 503 with Retry-After, durable writes wait in the outbox; after recovery the same session works, the outbox drains and the client receives the event |
| `CallSignalingTests`, `IceServersTests` | Every tab rings and the first answer wins, SDP/ICE only between the two sockets, block forbids calling both ways, groups and outsiders refused, busy, ring timeout, decline, offline callee, dropped socket ends the call, signalling across two nodes, TURN REST credentials |
| `VoiceChannelTests` | Members get room-scoped 5-minute LiveKit tokens (3 people, same room, own identity), outsiders 404, text channels and messages to voice channels refused, removing a member calls RemoveParticipant, deleting the channel deletes the room, the audit removes non-members, voice states |
| `LiveKitInteropTests` | Against a real LiveKit server: the room service accepts our admin token, `/rtc/validate` accepts our join token, a wrong secret is refused |
| `LiteStreamTests` | Production profile: relay drains the outbox into every consumer; T08 in-process; **T12** a lost final Pub/Sub event is revealed by the head and repaired from the log; live frames equal logged events |
| `MessageMutationTests` | Edit with `If-Match` (428/409), no-op edits, author/moderator rules, tombstones, desired-state reactions, limits, replay |
| `MessagingApiTests` | Idempotent replay, **T03** key reuse → 409, keyset history, limits, access revocation |
| `SendTransactionTests` | **T04** rollback leaves no message/event/command/outbox row/counter; the naive `MAX(seq)+1` allocation collides |
| `ModularityTests` | No module reaches into another module's internals; no cycles |
| `OpenApiContractTests` | `contracts/openapi.yaml` matches the running API |

After an intentional API change, regenerate the contract and commit it:

```bash
./gradlew test -PupdateContract
```

## API conventions

- Base path `/api/v1`. Contract: [contracts/openapi.yaml](contracts/openapi.yaml).
- Authentication: HttpOnly session cookie `CONNECT_SESSION`. Unsafe requests must send `X-XSRF-TOKEN`
  with the value of the `XSRF-TOKEN` cookie (`GET /api/v1/auth/csrf` issues it).
- Errors: RFC 9457 `application/problem+json` with a stable `code` and the `requestId`, which is also
  returned in the `X-Request-Id` header and written to every log line.

## Layout

```text
core/                                   business logic, no web dependencies
  src/main/java/com/connect/core/
    identity/                           feature module (Spring Modulith)
      AccountService, ExternalIdentityService   public API
      dto/ exception/                   shared with other modules and api
      model/ repository/                internal
    community/ messaging/               servers, channels, direct messages, messages, event log, outbox
    social/                             friends, requests, blocks
    notification/                       read state, unread counts, mention notifications
    activity/                           read model built from the stream (consumer inbox)
    shared/                             error model, clock (open module)
  src/main/resources/db/migration/      Flyway migrations
stream/                                 outbox relay, Kafka/direct transports, consumers (no web)
api/                                    Spring Boot application (HTTP)
  src/main/java/com/connect/
    ConnectApplication
    api/identity/                       controllers per feature
    api/security/                       sessions, CSRF, Google OIDC, CurrentUser
    api/realtime/                       WebSocket gateway, Redis fan-out subscriber, presence
    api/ratelimit/                      token-bucket rate limiting (@RateLimited)
    api/calls/                          call state (Redis), ICE servers and TURN credentials
    api/voice/                          LiveKit tokens, room service client, revocation and audit
    api/web/ api/config/                problem details, request ids, OpenAPI
compose.yaml / compose.full.yaml        local dependencies / full two-node stack with Kafka
contracts/openapi.yaml                  published REST contract
contracts/asyncapi.yaml                 realtime (WebSocket) protocol
docs/                                   spec, roadmap, ADRs
```

## Decisions

- [ADR-0001](docs/adr/0001-modular-monolith.md) Modular monolith: core and api build modules, verified feature boundaries
- [ADR-0002](docs/adr/0002-postgresql.md) PostgreSQL instead of MySQL
- [ADR-0003](docs/adr/0003-session-cookies.md) Server-side sessions instead of JWT in localStorage
- [ADR-0004](docs/adr/0004-external-identity-linking.md) Google OIDC and account linking policy
- [ADR-0005](docs/adr/0005-realtime-gateway.md) Native WebSocket gateway with log-based catch-up
- [ADR-0006](docs/adr/0006-outbox-kafka-fanout.md) Transactional outbox, Kafka consumer groups, Redis fan-out, lite profile
- [ADR-0007](docs/adr/0007-relationships-and-direct-messages.md) Relationships and direct messages
- [ADR-0008](docs/adr/0008-presence-typing-unread.md) Presence, typing, read state and mentions
- [ADR-0009](docs/adr/0009-rate-limiting-and-degraded-modes.md) Rate limiting, Redis outages and revocation hardening
- [ADR-0010](docs/adr/0010-one-to-one-calls-webrtc.md) One-to-one calls with plain WebRTC
- [ADR-0011](docs/adr/0011-voice-channels-livekit.md) Voice channels through a LiveKit SFU

## Docker image

```bash
docker build -t connect-backend:dev .
```

Multi-stage, layered (dependencies change rarely, so updates pull a small layer), runs as a non-root user.
CI publishes images to `ghcr.io/ynnhi2607/connect-be`.
