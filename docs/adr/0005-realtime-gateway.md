# ADR-0005: Native WebSocket gateway with log-based catch-up

- Status: accepted; the in-process "announce after commit" hop is superseded by
  [ADR-0006](0006-outbox-kafka-fanout.md) (outbox, Kafka, Redis fan-out). Everything else stands.
- Date: 2026-12-17

## Context

Clients need new messages, edits and reactions within milliseconds, must survive reconnects without
missing or duplicating anything, and one slow client must not slow down anyone else. Phase 3 will add
several nodes behind a load balancer.

## Decision

- **Native WebSocket** at `/ws/v1` with a small JSON protocol (`contracts/asyncapi.yaml`), not STOMP:
  we need our own per-socket queues and ordering rules, and STOMP's broker semantics would hide them.
- **The event log is the source of truth; live delivery is an accelerator.** Every durable change is a
  `channel_events` row with a contiguous per-channel `seq`. The socket pushes events best effort;
  `GET /channels/{id}/events?after&through` returns any range exactly; `GET /channels/{id}/head` is the
  watermark clients poll every 15-30 s with jitter to repair lost events (including a lost final one).
- **Subscribe protocol without a gap**: the server registers the route, then reads the head and replies
  `subscribed(head)`. The client buffers live events, fetches `(cursor, head]`, applies strictly in order,
  ignores `seq <= cursor` and never skips a missing sequence.
- **Bounded resources per socket**: one writer (virtual thread) per socket and a mailbox of 128 frames /
  256 KiB. Producers never block. Ephemeral frames are dropped under pressure; a durable frame that does
  not fit closes the socket with 4009 RESYNC_REQUIRED so the client reloads a snapshot. Also bounded:
  subscriptions per socket, sockets per user, inbound frame size, idle time.
- **Announce after commit**: events are published inside the writing transaction and relayed with
  `@TransactionalEventListener(AFTER_COMMIT)`, so rolled-back changes are never shown.
- **Security**: the handshake requires the session cookie and an allowlisted `Origin` (cross-site
  WebSocket hijacking; CSRF tokens do not apply to handshakes). Every subscription is authorised and
  access is re-checked after the route exists. Removal from a server, channel or server deletion and
  logout close the affected subscriptions; a periodic check closes sockets whose HTTP session ended.
- Reaction events carry the resulting count (canonical state), so clients can mix REST snapshots and
  events without double counting.

## Consequences

- Correctness does not depend on the transport: phase 3 can replace the in-process relay with outbox,
  Kafka and Redis Pub/Sub, which may duplicate or drop, without changing the client algorithm.
- In phase 2 live events only reach sockets on the node that committed them; clients on other nodes
  still converge through head polling until phase 3.
- Events already delivered before a revocation committed cannot be recalled (bounded, documented race).
