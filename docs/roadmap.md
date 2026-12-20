# Roadmap

`spec.md` is the reference design for the messaging core. This file records the delivery plan and
where the project deliberately deviates from the spec.

## Deviations from spec.md

| Spec says | We do | Why |
|---|---|---|
| Maven, monorepo | Gradle; three repositories (`connect-be`, `connect-frontend`, `connect-deploy`) | Existing CI/CD and GHCR images are per repository. The REST contract lives in `contracts/openapi.yaml` here and the frontend generates its types from it. |
| Voice/video is a non-goal | Phase 5: 1:1 calls over plain WebRTC, voice channels over an SFU | Product requirement. See ADRs when the phase starts. |
| Servers and channels only | Also friends, blocks, DMs and group DMs | DMs are modelled as channels (`kind = DM / GROUP_DM`) so they reuse the same sequencing, outbox and realtime path. |
| Kafka in every environment | `full` profile (Kafka, two API nodes) locally and in CI; `lite` profile (single node, outbox → in-process consumers → Redis) in production | Production runs on a 1 GB VM. The transport sits behind a port so both profiles share the domain code ([ADR-0006](adr/0006-outbox-kafka-fanout.md)). Benchmarks are only quoted from the `full` profile. |

## Phases

| Phase | Scope | Exit gate | Status |
|---|---|---|---|
| 0 | Foundation: PostgreSQL + Flyway, Redis sessions, CSRF, Google OIDC, Problem Details, modules, Testcontainers, OpenAPI contract, CI | Clean clone builds; auth and OIDC tests green on real infrastructure | Done |
| 1 | Servers, channels, roles, invites; idempotent transactional send; keyset history; edit/delete/reactions | T01–T06 | Done |
| 2 | Native WebSocket gateway, snapshot + catch-up, bounded per-session queues | T11, T13, T17 | Done |
| 3 | Transactional outbox, Kafka, Redis fan-out, two nodes, consumer inbox, `lite` profile | T07–T12 | Done |
| 4a | Usernames, friends, blocks, 1:1 and group DMs (DMs are server-less channels), per-user realtime hints | Crossing requests, block privacy, DM access and revocation tests | Done |
| 4b | Presence, typing, read state, unread counts, mention notifications, authorised watch lists | Monotonic capped read state, inbox-deduplicated mentions, presence transitions across sockets, typing throttle | Done |
| 4c | Rate limiting (Redis token buckets, degraded local mode), Redis outage policy, revocation audit | T14, T15 | Done |
| 5a | 1:1 calls with plain WebRTC (own signalling over the gateway, coturn) | Call across NATs; blocked users cannot call | Done in code; cross-NAT check with TURN pending on the VM |
| 5b | Voice channels and screen share through a LiveKit SFU | 3+ participants; revoking membership disconnects | Done in code; production LiveKit hosting to decide |
| 6 | Observability (Prometheus, Grafana, OTel), k6 load tests, fault lab | Raw benchmark reports committed | |
| 7 | Production rollout, README, demo | Repeatable demo; honest numbers | |

Test ids (T01…) refer to the matrix in `spec.md` §10.
