# Connect

[![Backend CI](https://github.com/ynnhi2607/connect-be/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ynnhi2607/connect-be/actions/workflows/ci.yml)
[![Frontend CI](https://github.com/ynnhi2607/connect/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ynnhi2607/connect/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

A real-time community chat in the spirit of Discord: servers and channels, direct messages, voice
rooms and video calls. This repository is the backend; the web client and the deployment setup live
in their own repositories.

[Live demo](https://connect-nanest.duckdns.org) ·
[Frontend](https://github.com/ynnhi2607/connect) ·
[Deployment](https://github.com/ynnhi2607/connect-deploy) ·
[Roadmap](docs/roadmap.md)

**Try it**: sign in on the live demo with `demo@connect.example` / `TryConnect-2026` (a shared account
with a friend, a server and a few messages), or create your own account.

## Contents

- [Features](#features)
- [Tech stack](#tech-stack)
- [Architecture](#architecture)
- [Quick start](#quick-start)
- [Demo](#demo)
- [API documentation](#api-documentation)
- [Tests](#tests)
- [Project layout](#project-layout)
- [Documentation](#documentation)
- [License](#license)

## Features

**Communities**
- **Servers and channels**: text and voice channels, owner, moderator and member roles
- **Invites**: expiring links with a use limit, or invite a friend directly from the server
- **Moderation**: promote, demote and remove members; removed members lose access immediately

**Messaging**
- **Live delivery** over WebSocket, with catch-up after a reconnect
- **Edits, deletes and reactions**, safe to retry on a flaky connection
- **Mentions and inbox**: `@username` mentions, unread badges per channel and server, typing indicators

**People**
- **Friends**: requests by username, accept, decline, block
- **Direct messages**: one-to-one and small groups, online presence
- **Profiles**: display name, username, profile picture

**Voice and video**
- **Voice channels** with screen sharing (LiveKit)
- **One-to-one calls**: voice or video between two browsers, relayed through a TURN server when needed
- **Call history**: every call leaves a line in the conversation (its length, or that it was missed or declined)

**Accounts**
- **Sign-in** with email and password or Google, with account linking
- **Sessions** in HttpOnly cookies with CSRF protection; light and dark themes in the client

## Tech stack

**Backend**
- **Language and framework**: Java 21, Spring Boot 4, Spring Modulith (module boundaries)
- **Security**: Spring Security 7, Spring Session (Redis), OAuth 2.0 / OIDC client
- **Persistence**: PostgreSQL 18, Spring Data JPA, JdbcClient, Flyway migrations
- **Realtime**: native WebSocket gateway, Redis Pub/Sub fan-out
- **Messaging**: transactional outbox; Apache Kafka 4 in the full profile
- **Voice and video**: LiveKit server SDK (room tokens), coturn (TURN credentials)
- **API**: REST with RFC 9457 problem details, springdoc-openapi

**Frontend** ([repository](https://github.com/ynnhi2607/connect))
- React 19, TypeScript, Vite, React Router, TanStack Query, Tailwind CSS 4, livekit-client

**Testing**
- JUnit 5 and Testcontainers (PostgreSQL, Redis, Kafka, LiveKit, an OIDC provider)
- Vitest, Testing Library and MSW in the client

**Delivery**
- Docker images built in GitHub Actions and published to GHCR
- Nginx with TLS on an Azure VM, manual production workflow ([deployment repository](https://github.com/ynnhi2607/connect-deploy))

## Architecture

```mermaid
flowchart LR
  B[Browser] -->|HTTPS, WebSocket| N[Nginx]
  N --> FE[Web client]
  N --> API[API and realtime gateway]
  API --> PG[(PostgreSQL)]
  API --> RD[(Redis)]
  B <-->|WebRTC| B2[Browser]
  B2 -.- T[TURN server]
  B <-->|voice rooms| LK[LiveKit]
  API -->|room tokens| LK
```

The backend is a modular monolith (one deployable, module boundaries checked in tests). PostgreSQL
holds all durable state, including an append-only event log per channel; Redis carries sessions,
presence, rate limits and the fan-out of live events to WebSocket connections. In production
everything runs on a single small VM; locally and in CI the same code also runs as two gateway nodes
and a worker connected through Kafka. Design notes for each area are in [docs/adr](docs/adr).

### How a message travels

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

## Quick start

1. **Requirements**: JDK 21, Docker, and Node.js 22 for the web client.
2. **Clone both repositories** side by side:
   ```bash
   git clone https://github.com/ynnhi2607/connect-be.git be
   git clone https://github.com/ynnhi2607/connect.git fe
   ```
3. **Optional settings**: `cp be/.env.example be/.env` for Google sign-in and local voice channels
   (everything else works without it).
4. **Start the backend**: `cd be && ./gradlew bootRun` (starts PostgreSQL and Redis from
   [compose.yaml](compose.yaml) and connects to them).
5. **Start the web client**: `cd fe && npm ci && npm run dev`.
6. **Open**:
   - Web client: http://localhost:5173
   - API: http://localhost:8080
   - Swagger UI: http://localhost:8080/swagger-ui.html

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

## Demo

<!--
  Short GIFs (10-20 s each) go in docs/images/. Replace each comment with the image line, e.g.
  ![Live chat](docs/images/chat.gif)
-->

**Live chat**: two browsers side by side, a message, a reaction and an edit arriving instantly.
<!-- ![Live chat](docs/images/chat.gif) -->

**Voice channel**: joining a voice room and sharing a screen.
<!-- ![Voice channel](docs/images/voice.gif) -->

**Video call**: a one-to-one call from a direct message.
<!-- ![Video call](docs/images/call.gif) -->

**Invites**: inviting a friend from a server and joining from the card in their messages.
<!-- ![Invites](docs/images/invite.gif) -->

## API documentation

- **Swagger UI** (local): http://localhost:8080/swagger-ui.html (disabled in production)
- **REST contract**: [contracts/openapi.yaml](contracts/openapi.yaml), checked against the running API in CI;
  the web client generates its types from it
- **Realtime protocol**: [contracts/asyncapi.yaml](contracts/asyncapi.yaml)

Main endpoints:

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/auth/register`, `POST /api/v1/auth/login` | Create an account, sign in |
| `GET /api/v1/me` | The signed-in user's profile |
| `POST /api/v1/servers`, `GET /api/v1/servers/{id}` | Create and open a server |
| `POST /api/v1/servers/{id}/invites`, `POST /api/v1/invites/{token}/join` | Invite and join |
| `GET`, `POST /api/v1/channels/{id}/messages` | History and sending |
| `POST /api/v1/dms` | Open a direct conversation |
| `POST /api/v1/channels/{id}/voice/token` | Join a voice channel (LiveKit room token) |
| `/ws/v1` (WebSocket) | Live events, presence, typing, call signalling |

Conventions:

- Base path `/api/v1`. Contract: [contracts/openapi.yaml](contracts/openapi.yaml).
- Authentication: HttpOnly session cookie `CONNECT_SESSION`. Unsafe requests must send `X-XSRF-TOKEN`
  with the value of the `XSRF-TOKEN` cookie (`GET /api/v1/auth/csrf` issues it).
- Errors: RFC 9457 `application/problem+json` with a stable `code` and the `requestId`, which is also
  returned in the `X-Request-Id` header and written to every log line.

## Tests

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

## Project layout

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

### Docker image

```bash
docker build -t connect-backend:dev .
```

Multi-stage, layered (dependencies change rarely, so updates pull a small layer), runs as a non-root user.
CI publishes images to `ghcr.io/ynnhi2607/connect-be`.

## Documentation

- [docs/spec.md](docs/spec.md): product specification
- [docs/roadmap.md](docs/roadmap.md): phases, scope and status
- [docs/adr](docs/adr): architecture decision records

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

## License

[MIT](LICENSE)
