# Relay — Backend-first real-time community messaging

**Version:** 1.0 | **Status:** implementation specification, not a deployed system | **Owner:** solo portfolio developer

## 1. Product and scope

Discord-inspired workspace for teams. A user registers, joins a server via invite, opens a text channel, sends/edits/deletes messages, reacts, sees typing/presence and reconnects without missing durable events. A second browser demonstrates cross-node fan-out. An engineering console exposes measured delivery latency, pending outbox rows, consumer lag and simulated fault controls restricted to a local dev profile. English product UI; minimal accessible chat layout. Voice/video, AI chat, federation, Kubernetes, sharding and end-to-end encryption are non-goals for v1. Never use Discord branding or imply affiliation.

**CV thesis:** design, build, test and explain durable messaging under contention, retries, partial failures and slow consumers; avoid claiming production scale or exactly-once delivery.

## 2. Architecture and chosen tradeoffs

Java 21, supported Spring Boot release (pin mutually compatible Spring Kafka, Security, Testcontainers and Flyway versions; check official compatibility at scaffold), Maven Wrapper, Spring MVC/JDBC + JPA for ordinary CRUD, PostgreSQL, Redis, Kafka, React/TypeScript/Vite/TanStack Query, native WebSocket JSON, Docker Compose, Nginx, GitHub Actions, Micrometer/Prometheus/Grafana, OTel. JDBC is deliberate for critical transaction SQL. Native WS avoids STOMP broker semantics; a single writer per session is mandatory. Virtual threads for blocking HTTP/JDBC after benchmarking; bound DB connections, admission, work queues and socket buffers independently. No reactive/JPA mixing merely for CV.

```mermaid
flowchart LR
  C[React browser] -->|HTTPS REST commands + history| A[API / WS node A]
  C2[React browser] -->|HTTPS REST commands + history| B[API / WS node B]
  A --> P[(PostgreSQL: messages, channel events, outbox)]
  B --> P
  P --> R[Ordered outbox relay]
  R -->|channelId key| K[(Kafka: relay.channel-events.v1)]
  K --> F[Fanout consumer group]
  K --> N[Notification consumer group]
  N --> P
  F --> D[(Redis Pub/Sub)]
  D --> A
  D --> B
  A -->|WebSocket events| C
  B -->|WebSocket events| C2
  A -->|TTL presence / rate limit| D
  B -->|TTL presence / rate limit| D
```

Start as one deployable application with modules; run two replicas in phase 3 with one designated relay role and independent worker role from the same codebase. Separate processes only when justified. PostgreSQL authoritative; Kafka internal event transport and replay; Redis volatile delivery accelerator, not message storage. Same Kafka group across gateway replicas alone would NOT broadcast to all users; fanout group publishes to Redis, every interested gateway subscribes. Redis Pub/Sub can drop messages, including the final event in a channel; catch-up + periodic watermark polling heals gaps.

## 3. Invariants / guarantees

- G1. A successful send response means message, event, idempotency record and outbox row committed in one PostgreSQL transaction. A timeout means unknown result, retry same command ID.
- G2. A command ID is scoped to channel + authenticated actor; same request hash returns same result; same ID with different payload returns 409. No duplicate effects even across two API instances.
- G3. Each channel has a contiguous committed event sequence (including create/edit/delete/reaction mutations); no global order. Tombstones/events are retained throughout v1 demo; if compacted later introduce snapshot + retention watermark / 410 reset. Never equate a Kafka offset with channel sequence. No client wall-clock ordering.
- G4. Relay retries at least once; crashes after broker ack before marking published may duplicate events. Consumer side effects deduped with unique inbox records in the same transaction as effects; WS clients dedupe on sequence/event ID. Redis fanout may duplicate/drop; eventual repair depends on PostgreSQL availability, authorized clients reconnecting/polling, and retaining events.
- G5. Auth checked at REST command, history, WS subscribe and fanout. Revoked membership invalidates local subscriptions; strict revocation serializes relevant access/membership checks, and each sensitive batch revalidates authoritative membership before delivery. Already delivered data cannot be revoked; in-flight delivery has a bounded race documented and tested. No arbitrary destination subscriptions.
- G6. Per-socket memory bounded. Drop/coalesce typing/presence under overload, never silently discard durable events and keep a client apparently current: signal resync or disconnect and catch up. No unbounded executor or client reorder buffer.
- G7. No claimed end-to-end exactly once; distinguish committed, broker-published, delivered, and read. Read cursor monotonic and capped by channel head. Avoid increment-only unread counters that double on replay.

## 4. Feature backlog / acceptance criteria

| ID | Feature | Priority | Acceptance criteria |
|---|---|---|---|
| F01 | Auth & sessions | P0 | Login/logout, hash passwords with Spring Security adaptive encoder, protected endpoints; session rotation/revocation, CSRF for cookie mutations; no tokens in URLs/logs |
| F02 | Server/channel & membership | P0 | Role OWNER/MODERATOR/MEMBER; expiring invite, atomic use limit; deny nonmembers history, subscribe, send |
| F03 | Send + timeline | P0 | Optimistic UI states pending/committed/failed; durable ACK; stable command IDs, cursor history and reconnect |
| F04 | Edit/delete/reaction | P1 | Version check for edit, tombstone, unique reaction, concurrency tests; all durable mutations use channel sequence |
| F05 | Stream / two nodes | P1 | Kafka keyed events, outbox, multi-node Redis fanout, duplicate/out-of-order catch-up |
| F06 | Presence/typing | P1 | Per-session heartbeat TTL; user online if any session live; expire; typing throttled, no durable log |
| F07 | Unread/mentions | P1 | Monotonic last-read message sequence; inbox dedup; notification preferences; no notification for private unauthorized channel |
| F08 | Attachments | P2 | Presigned object-storage upload, size/type checks, pending/ready state, orphan cleanup; download auth |
| F09 | Fault lab | P1 | Dev-only faults: relay stops, crash after ack, offline client, hot channel, slow socket, stale edit; visible metrics |
| F10 | Search | P2 | PostgreSQL full-text + access filtering; compare plans, not Elasticsearch until measured need |

## 5. Data model / indexes (logical PostgreSQL schema)

IDs UUID unless otherwise stated; all timestamps timestamptz server-side. Flyway migrations, constraints mandatory. Use BIGINT sequence in DB and decimal-string representation in wire JSON (JavaScript precision).

| Table | Critical columns and constraints |
|---|---|
| users | id PK, email UNIQUE, password_hash, display_name, created_at |
| servers | id PK, owner_id FK, name |
| server_members | (server_id,user_id) PK, role, joined_at |
| channels | id PK, server_id FK, name, event_head BIGINT NOT NULL DEFAULT 0 |
| invites | token_hash PK, server_id, expires_at, max_uses, used_count, revoked_at |
| messages | id PK, channel_id FK, author_id FK, created_seq BIGINT, body, version, deleted_at, created_at, edited_at; UNIQUE(channel_id,created_seq) |
| reactions | (message_id,user_id,emoji) PK; foreign keys |
| channel_events | (channel_id,seq) PK, event_id UNIQUE, type, actor_id, payload JSONB, created_at |
| commands | (channel_id,actor_id,command_id) PK, request_hash, result JSONB |
| outbox | id BIGINT GENERATED AS IDENTITY PK, event_id UNIQUE FK to channel_events(event_id), channel_id, seq, attempts, next_attempt_at, published_at, last_error |
| consumer_inbox | (consumer_name,event_id) PK, processed_at |
| read_state | (channel_id,user_id) PK, last_read_message_seq |
| notifications | id PK, user_id, event_id, kind, read_at; UNIQUE(user_id,event_id,kind) |

Indexes: messages(channel_id,created_seq DESC) supports keyset history; channel_events PK supports catch-up; outbox pending partial index on (id) WHERE published_at IS NULL; notifications(user_id,created_at DESC) if created_at added; server_members(user_id,server_id). Add FKs/indexes based on EXPLAIN ANALYZE. History includes tombstones or deliberately filters them; event catch-up must never silently skip sequence. Retention of commands at least full supported retry window; start unlimited in demo and document cleanup policy. Avoid offset pagination.

## 6. Commands, concurrency and transaction boundary

**Send message:** POST /api/v1/channels/{channelId}/messages with `Idempotency-Key: <UUID>`; body `{ "body": "hello" }`. Actor comes from session, not request. 201 first execution, 200 replay (same canonical result), 409 key mismatch, 403 access denied, 422 validation, 429 rate-limited. Check existing committed key before charging a new rate-limit token where practical. Limit text length and payload bytes. Canonical request hash includes command kind, resource and normalized payload.

One transaction, READ COMMITTED:

```text
1. Verify membership and lock membership row FOR SHARE (revocation UPDATE/DELETE conflicts).
2. SELECT event_head FROM channels WHERE id=? FOR UPDATE;
3. Lookup command by (channel, actor, commandId). If present compare hash and return saved result.
4. Validate domain action; for edit, require expected version; for reaction, insert/delete desired state (no toggle).
5. UPDATE channels SET event_head=event_head+1 WHERE id=? RETURNING event_head;
6. Insert/update message projection; insert channel_events(seq, event_id, payload).
7. Insert outbox row with same event identity and insert commands canonical result.
8. Commit; only then respond committed. Never call network/broker in this transaction.
```

Use a consistent lock hierarchy: membership -> channel -> message; avoid cross-channel writes in one transaction. Handle deadlock/serialization retry with bounded attempts and jitter; reuse command ID. Counter update rolls back with transaction, unlike a PostgreSQL sequence. Lock is a deliberate hot-channel bottleneck, independent channels parallelize. Measure DB lock wait and compare against naive read-modify-write baseline; later consider per-channel actor/sequencer or batching only after measurement. Never substitute `synchronized` for a cross-instance DB constraint. Reactions use desired state PUT/DELETE + unique constraint; no-op returns canonical result without allocating event seq. Invite use atomic conditional UPDATE with limit/expiry and membership insert in same transaction; define repeated joins as no-op.

## 7. REST / WebSocket contracts

| Method + path | Semantics |
|---|---|
| POST /api/v1/auth/register, /login, /logout | Session auth, HttpOnly Secure SameSite cookies under TLS; CSRF token for writes; allowlist Origin for WS; session expiry and revalidation |
| GET/POST /api/v1/servers | List joined / create |
| POST /api/v1/invites/{token}/join | Membership, rate limited |
| GET/POST /api/v1/servers/{id}/channels | List/create, role check |
| POST /api/v1/channels/{id}/messages | Idempotent send |
| PATCH /api/v1/channels/{id}/messages/{messageId} | If-Match version + command ID; 409 conflict |
| DELETE /api/v1/channels/{id}/messages/{messageId} | Idempotent tombstone, command ID |
| PUT/DELETE /api/v1/channels/{id}/messages/{messageId}/reactions/{emoji} | Set/remove desired state, command ID |
| GET /api/v1/channels/{id}/messages?before=seq&limit=50 | Keyset by created_seq; limit max 100; return nextBefore |
| GET /api/v1/channels/{id}/events?after=seq&through=seq&limit=200 | Ascending catch-up, bounded immutable event range; return nextAfter, head |
| GET /api/v1/channels/{id}/head | Authoritative committed watermark; cheap query, client polls every 15–30s with jitter |
| PUT /api/v1/channels/{id}/read-state | `lastReadMessageSeq`; SQL GREATEST, validate exists or clamp to latest message |
| GET /api/v1/notifications | Cursor paginated |
| GET /actuator/prometheus | Internal/admin only |

**Initial snapshot:** GET timeline returns messages and snapshot event head from same REPEATABLE READ transaction; client loads recent history, not entire event log. Subscribe/catch-up using snapshot head. Older messages fetched on scroll. UI maintains projection and event cursor separately from history pagination. If browser doesn't have its projection cached, fetch fresh snapshot rather than blindly trusting saved cursor.

**WS /ws/v1:** authenticated session cookie, origin check, heartbeat 25s, connection limits, frame limits. Client subscribes `{ "type":"subscribe", "channelId":"uuid", "after":"42" }`; server responds `subscribed` only after registering local route and Redis subscription (Redis subscription shared/reference-counted), with authoritative `head`. Client buffers live events while fetching `/events?after=42&through=head`. Merge by seq; apply only contiguous sequence; ignore <= cursor. Gap triggers bounded catch-up, polling also repairs a final missing event. On buffer overflow request fresh snapshot or reconnect. On reconnect exponential backoff + jitter; cancel stale requests via generation token. Heartbeat/revocation failures trigger reconnect/re-auth. `typing` is volatile, throttled, with expiration. Close unauthorized sockets/subscriptions; do not leak presence or messages.

Event envelope:

```json
{"schemaVersion":1,"eventId":"uuid","channelId":"uuid","seq":"43","type":"message.created","actorId":"uuid","occurredAt":"2026-01-01T00:00:00Z","payload":{"messageId":"uuid","body":"hello","version":1,"createdSeq":"43"}}
```

Edit/delete/reaction payloads contain canonical state delta + entity ID/version. Unknown schema version must not be silently skipped. Errors use RFC 9457 Problem Details with correlation ID; never expose stack traces or passwords.

## 8. Streaming implementation

- Kafka topic `relay.channel-events.v1`, 6 partitions for demo (fixed during tests); key `channelId`. Local single broker for convenience, optional 3-broker profile RF=3/min ISR=2 for durability experiments. `acks=all`, idempotent producer, bounded delivery timeout; no durability claims for a single-node broker. Ordering only within partition; don't change partition count casually; plan migration.
- Relay baseline: one active relay using PostgreSQL session advisory lock on dedicated pinned connection or designated single worker (failover explicitly tested). Select unpublished rows by ascending id; publish and await acknowledgement before mark. For same channel, transactions acquire row lock before inserting outbox so ID order respects commit order. Do not skip an earlier pending row for same channel. Simple baseline blocks on poison/head-of-line failures, exposes lag; advanced shard-lanes with exclusive ownership and order guard, not blind `SKIP LOCKED`. Release relay lock on lost connection; avoid overlapping publishers on failover; duplicate/late events handled downstream. Store attempts/backoff. Stop and alert on permanent poison rather than silently jumping required sequence. Admin repair/replay audited.
- Crash after commit before publish: pending outbox survives. Crash after Kafka ack before mark: retry creates possible duplicate. Kafka producer idempotence does not dedup a new application publish after restart. If ack fails/unknown, retry same event ID.
- Fanout group: process Kafka partitions in order, publish to Redis `relay:live:{channelId}`, commit Kafka offset only after successful publish. Redis subscribers receive on all interested nodes; publish success does not guarantee WS delivery. Durable recovery via events API, not Redis. Keep Redis subscriber executor bounded.
- Notification group: INSERT consumer_inbox ON CONFLICT DO NOTHING, create notification/read projection and inbox record in one transaction, commit Kafka offset afterwards. Duplicate side effects blocked by DB uniqueness. Retry transient failures; use dead-letter/quarantine for noncritical notifications with explicit replay policy and alert. Never claim notification exactly once beyond scoped DB effects.
- Per session: bounded mailbox (e.g. max 128 events AND 256 KiB), one send loop, send timeout. Drop/coalesce ephemeral entries; overflow durable -> close with application code 4009 RESYNC_REQUIRED. Do not let one slow socket block consumer or other sessions. Limit buffered client events (e.g. 512), subscriptions per session, request body size and connections/user.
- Redis token bucket Lua atomically refills/checks/decrements using Redis server time or consistent time source; per-user + per-channel + IP pre-auth limits, return Retry-After. Redis failure policy: fail closed for new writes requiring limit or conservative local degraded limiter with explicit tradeoff; history/catch-up remain available under DB capacity. Multi-device presence: per-session expiry keys or zset, atomic updates, expiry reconciler; TTL only approximate.
- Hot-channel read experiment: keyset + immutable page cache, single-flight by channel/page/access scope, short TTL + versioned keys, bounded cache/in-flight registry. Auth before lookup. Prove DB query reduction for repeated same-page requests; don't cache mutable latest page without invalidation/version strategy.

## 9. Security & performance engineering

Role checks use server membership; private channels optional after baseline. Session state shared via Spring Session Redis or database; choose one (Redis for demo) and document degraded mode. CSRF protection, Origin allowlist, CORS exact origin, per-resource access checks, escaped text, sanitized Markdown if added, content length, credentials outside git, TLS reverse proxy, no PII in metrics, audit moderation. Validate object storage metadata before making attachment available. All local fault controls `dev` only and never exposed publicly.

Benchmark with pinned hardware, OS, JDK, container resource limits, dataset, partition count, run command, warmup and duration. Initial hypotheses (not measured): 1,000 concurrent WS connections, 100 committed messages/s across >=20 channels for 10 min; p95 HTTP commit <200 ms, p95 commit-to-client observation <500 ms on local machine under stated conditions, error rate <1% excluding deliberate 429/faults; zero duplicate DB effects and zero unrepaired durable gaps after recovery. Increase load until saturation; document actual p95/p99 and tradeoffs, don't fudge targets. Measure fanout separately (deliveries/s vs sends/s). Single hot channel 100 concurrent writers; compare DB lock waits and throughput with spread channels. Load generator verifies per-client event seq and logical dedup, not just status codes. End-to-end latency uses synchronized clocks or client-local send/receive measurement with documented method.

Metrics: API duration/error; transaction/DB pool wait; message commits; lock wait; outbox pending/oldest age/publish retry; Kafka consumer lag; fanout rate; socket connection count, queue size, dropped ephemeral, overflow disconnect; catch-up count/gaps; Redis latency and hit ratio. Bounded cardinality (no userId/channelId in labels); correlation IDs/event IDs in logs/traces; sample traces; Grafana dashboards and runbook.

## 10. Test matrix / failure demonstrations

| Test | Stimulus | Expected invariant |
|---|---|---|
| T01 | 100 synchronized writers in one channel, two app instances | 100 unique commits, contiguous seq, matching outbox count |
| T02 | 50 parallel same-key requests across replicas | 1 message, 1 event; all successful replies same ID/seq |
| T03 | same key, different request | 409, no extra event |
| T04 | rollback after message write | no committed message/event/outbox/counter change |
| T05 | two simultaneous edits with same expected version | one success, one conflict |
| T06 | repeated reaction add/remove, invite last-use contention | no duplicates; no oversubscribed invites |
| T07 | stop Kafka, send 20 messages, recover broker | durable ACKs, outbox accumulates/drains, ordered catch-up |
| T08 | kill relay after ack before mark | duplicate transport possible, no duplicate consumer side effects |
| T09 | crash consumer after DB commit before offset commit | inbox replay has no second notification |
| T10 | WS node A/B same channel, different sessions | both get event; no consumer-group broadcast mistake |
| T11 | disconnect A, send events then reconnect | contiguous catch-up, duplicate suppression |
| T12 | drop final Redis pub/sub event while connected | head poll triggers repair without a later event |
| T13 | slow socket + 100 healthy clients | bounded memory; close slow session; healthy clients continue |
| T14 | unauthorized subscribe/history, role revoked | denied; stale subscription closed, in-flight caveat documented |
| T15 | Redis outage, recovery, rate burst | explicit degraded policy; catch-up and limiter behavior |
| T16 | hot channel reads 1,000 times vs 20 channels | record lock wait, DB queries, p95/p99; show optimization comparison |
| T17 | initial snapshot/subscribe race, old request completes after switch | no gap or cross-channel leakage |
| T18 | virtual threads vs platform pool | same correctness, compare throughput/p99/CPU/DB saturation |

Use JUnit 5 + Testcontainers real Postgres/Kafka/Redis (not H2 for locking). Use barriers/latches, timeouts, Awaitility; avoid sleep-based races. Integration tests run two app contexts/processes for cross-instance claims. Playwright two browser contexts for UI reconnect/permissions. k6 for HTTP + WS; custom assertion for stream seq and latency; repeat runs. Include regression tests for all fixes. CI `./mvnw verify`, frontend lint/typecheck/test/build, integration profile with Docker, dependency scanning, no flaky tests ignored. Record raw reports, actual environment and limitations in docs/benchmarks.

## 11. Implementation plan (8–10 weeks, scope adjustable)

| Phase | Deliverable | Exit gate |
|---|---|---|
| 0 / days 1–3 | monorepo, Compose Postgres, Flyway, CI, ADRs, React shell | clean clone starts; migration and smoke tests pass |
| 1 / week 1–2 | auth, server/channel, CRUD, transactional send, timeline | T01–T06 including two-node DB tests; no Kafka required |
| 2 / week 3 | native WS, snapshot/reconnect, bounded queues | local real-time and T11/T13/T17; use DB catch-up as source |
| 3 / weeks 4–5 | outbox, Kafka, Redis fanout, two API instances, consumer inbox | T07–T12 and fault scripts; end-to-end integration |
| 4 / week 6 | presence/read state, rate limiting, permission revocation | T14–T15; security review |
| 5 / week 7 | observability, load test, hot-channel profiling, single-flight | publish baseline/optimized raw results and bottleneck |
| 6 / week 8+ | deploy, README, 3-minute demo, polish; optional attachment/search | repeatable demo, clean install, honest CV metrics |

## 12. Repository layout / agent protocol

```text
relay/
  backend/                       # Maven, Java
    src/main/java/com/relay/
      identity/ community/ messaging/ realtime/ streaming/ notification/ shared/
    src/main/resources/db/migration/
    src/test/                    # unit and integration (Testcontainers)
  frontend/src/features/{auth,channels,messages,realtime,lab}/
  contracts/openapi.yaml
  contracts/asyncapi.yaml
  infra/compose.yaml
  infra/monitoring/
  load-tests/
  docs/{spec.md,adr/,benchmarks/,runbook.md}/
  AGENTS.md
  README.md
```

Feature slices with web/application/domain/infrastructure when justified. Keep domain rules framework-independent where useful; use Spring transaction service for write boundary; no generic base service/repository or premature microservice framework. Each PR: one feature, migration/contract changes, negative tests, run commands/results, ADR if changing guarantees. Read spec before coding. Do not scaffold all phases in one generation.

## 13. Portfolio and interview script

README: one architecture diagram, invariants, five-minute setup, demo accounts (dev only), API contracts, screenshots, ADRs, fault scenarios, benchmarks with hardware/raw reports, known limitations. Demo: two tabs on different nodes -> concurrent sends -> retry same command -> broker down -> outbox increases -> recover -> offline catch-up -> slow-client backpressure -> Grafana. Show failing naive test before fix, not just final happy path. Explain why DB lock vs optimistic CAS, Kafka vs Redis, outbox vs dual write, per-channel order vs global order, at-least-once vs exactly-once, virtual threads vs pool, and bottleneck of hot row. Avoid unsupported CV statistics. After implementation, CV bullets can say: “Built a Java/Spring Boot and React messaging platform with Kafka event streaming, transactional outbox, idempotent commands and multi-node WebSocket fan-out.” Add measured numbers only from verified benchmark runs.

## 14. Research references / engineering reading

- Discord engineering, hot partitions and coalescing: https://discord.com/blog/how-discord-stores-trillions-of-messages
- Kafka ordering and groups: https://kafka.apache.org/10/documentation/ (conceptual reference; use chosen version's current config docs)
- Redis Pub/Sub delivery semantics: https://redis.io/docs/latest/develop/pubsub/
- PostgreSQL row locks: https://www.postgresql.org/docs/17/explicit-locking.html
- Spring STOMP ordering caveat: https://docs.spring.io/spring-framework/reference/web/websocket/stomp/ordered-messages.html (contrast with native WS choice)
- Runnable research: https://github.com/onrcanogul/transactional-outbox-inbox ; https://github.com/wasiliy-strecker/transactional-outbox-relay (review license and tests; not independently executed)
- Agent skills reference: https://github.com/Dancan254/spring-boot-skills (audit before use; pin compatible dependencies)

Decisions assumed: solo developer, Java 21, browser text chat, native WebSocket, modular monolith; no exact infra budget or target hardware supplied. All performance targets are hypotheses. This document is a proposed design; implementation, real infrastructure tests, and production security audit remain to be done.
