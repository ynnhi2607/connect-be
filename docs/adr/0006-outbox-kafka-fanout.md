# ADR-0006: Transactional outbox, Kafka consumer groups and Redis fan-out

- Status: accepted
- Date: 2026-12-18

## Context

Phase 2 announced events in-process after commit, so live delivery only reached sockets on the node
that wrote the event. We need every gateway node to get every event, other consumers (read models,
later notifications) to process each event once in effect, and no event lost when the process or the
broker fails between the database commit and the publish. Production is a single 1 GB VM that cannot
run a Kafka broker.

## Decision

- **Transactional outbox, no dual write.** The write path inserts `channel_events` and an `outbox` row
  in the same transaction, while holding the channel row lock, so for one channel the outbox id order is
  the commit order. Nothing talks to a broker inside the transaction. The transaction also issues
  `NOTIFY outbox_pending` (delivered only on commit).
- **One relay, chosen by an advisory lock.** Every node may run the relay; the one holding
  `pg_try_advisory_lock` on a pinned connection is active, the others retry every few seconds. The same
  connection `LISTEN`s, so the relay wakes on commit instead of polling hard (1 s safety poll). It scans
  pending rows by id, sends them, awaits each acknowledgement in order and only then marks them. A
  failing row is never skipped: it blocks the rows behind it, its attempts and last error are stored and
  the relay backs off exponentially (capped). Published rows are purged after a retention period.
- **Kafka (full profile).** Topic `relay.channel-events.v1`, 6 partitions, key = channel id, so a
  channel's events keep their order. Idempotent producer, `acks=all`. Every consumer is its own consumer
  group (`relay-fanout`, `relay-activity`); offsets are committed per record after the side effect.
  Fan-out retries forever (skipping would hide events from every live client); projections retry a
  bounded number of times and then go to `relay.channel-events.v1.dlt` for an explicit replay.
- **Redis Pub/Sub fan-out.** The fan-out group publishes each event once to `relay:live:{channelId}`.
  Every gateway pattern-subscribes and forwards to its local sockets, dispatching on one thread in
  arrival order through a bounded queue. Access revocations are broadcast on `relay:control` so a
  removal committed on one node closes subscriptions on all nodes.
- **Consumer inbox.** A consumer with side effects inserts `(consumer, event_id)` into `consumer_inbox`
  in the same transaction as the effect and skips the event if the row already exists. The first such
  consumer maintains `channel_activity` (message count, last activity), which phase 4 uses for unread
  badges.
- **Lite profile (production).** `app.stream.transport=redis`: the relay hands each event to the same
  consumers in-process (fan-out to Redis, projection with inbox). An event counts as published only when
  all consumers succeeded, so failure handling and duplicates behave as with Kafka. Same image, same
  database schema; switching profile is configuration only.
- **Roles.** `app.stream.relay.enabled` and `app.stream.consumers.enabled` let one image run as
  gateway-only nodes and a worker (`compose.full.yaml`).
- **Fault injection.** `StreamFaults` hooks (crash after publish, crash after consume, drop live
  delivery) are no-ops in production and drive the T07-T12 tests.

## Consequences

- Delivery is at least once end to end. Duplicates come from relay crashes after an acknowledgement and
  from consumer crashes before an offset commit; clients drop `seq <= cursor`, consumers use the inbox.
- Redis Pub/Sub can lose messages, including the last one in a channel. Clients repair through head
  polling and catch-up from the log (T12); correctness never depends on Redis.
- A poison event blocks the relay (head-of-line) instead of being skipped. That is deliberate: skipping
  would create a gap in a channel's sequence. Pending count and attempts make it visible (metrics in
  phase 6).
- Between a leader losing its connection and a standby taking over, two relays can briefly overlap;
  that can only produce duplicates or out-of-order duplicates, which downstream tolerates.
- Kafka offsets are never used as channel sequence numbers.
- The lite profile has no broker replay: a new consumer added later cannot re-read history from Kafka
  and would need a backfill from `channel_events`.
