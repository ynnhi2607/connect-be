# ADR-0007: Relationships and direct messages

- Status: accepted
- Date: 2026-12-19

## Context

People need to find each other, become friends, block abusers and talk outside servers, one to one or
in small groups. Display names are not unique, so they cannot be used to find someone. Conversations
must get the same guarantees as server channels (ordering, idempotency, realtime delivery, catch-up).

## Decision

- **Usernames.** A unique handle (`a-z 0-9 _ .`, 2-32), generated at sign-up from the display name
  (accents stripped, random 4-digit suffix) and changeable; the unique constraint decides races.
  Existing accounts were backfilled by the migration.
- **Relationships as one resource per other user** (`PUT/DELETE /relationships/{userId}`, Discord's
  model): friend requests (one row per direction), friendships (one row per unordered pair, canonical
  `user_low < user_high` in PostgreSQL's uuid order) and directional blocks.
- **Per-pair serialisation.** Every change to a pair runs under a transaction-scoped advisory lock on
  the pair (`PairLocks`), so crossing requests become one friendship and accept/cancel/block races end
  in one consistent state (tested with 10 pairs requesting each other simultaneously).
- **Blocks stay private.** A blocked user's request gets the same answer as any refused request; the
  blocker sees `BLOCKED`, the blocked user sees nothing.
- **Direct messages are channels without a server** (`kind = DM / GROUP_DM`, access from
  `channel_participants`). Sending, history, edits, reactions, the event log, outbox, fan-out and
  catch-up are reused unchanged.
  - 1:1: one per pair (`direct_pairs`, created under the pair lock); allowed between friends or people
    sharing a server, never across a block. A later block makes the conversation read-only: the check
    runs in the write path while the participant row is share-locked.
  - Groups: 3-10 people, built from the creator's friends; anyone may add friends, the owner may
    remove people, the last one out deletes the group, ownership passes on when the owner leaves.
    Removal deletes the participant row before locking the channel (the writers' lock order), so a
    removed person cannot write afterwards, and their live subscriptions close on every node.
- **Hints instead of pushed state.** Relationship and conversation changes, and new direct messages,
  send an ephemeral `hint {topic}` frame to the affected users' sockets (through Redis on all nodes);
  clients refetch over REST. Hints carry no state, so losing or duplicating one is harmless, and
  clients also refetch after every reconnect.

## Consequences

- One code path for all messaging; the direct message list orders by the `channel_activity`
  projection from phase 3 (it may lag the log by a moment).
- The home page needs an open socket even without channel subscriptions (for hints).
- Unread counts, typing and presence come in phase 4b; rate limiting of requests in 4c.
