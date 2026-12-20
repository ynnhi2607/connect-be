# ADR-0008: Presence, typing, read state and mentions

- Status: accepted
- Date: 2026-12-19

## Context

A chat needs to show who is online, who is typing, which channels have something new and when you
were mentioned. These signals differ in durability: presence and typing are volatile and high
frequency; unread counts and mentions must be correct after reconnects, duplicates and replays.

## Decision

- **Read state, not counters.** `read_states(user, channel, last_read_seq)` moves only forward
  (`greatest()`) and is capped at the channel head. Unread and mention counts are computed from the
  message log and notifications on demand (`GET /me/unread`), so a replayed or duplicated event can
  never inflate them. Without a read state, only messages after the user joined count.
- **Mentions through the stream.** A `notifications` consumer parses `@username`, notifies only people
  who can read the channel (never through a private channel or a group they are not in), not the author,
  and not across a block. The inbox row and the notifications commit together, with
  `UNIQUE(user, event, kind)` as a second guard. Reading a channel past a mention reads it.
- **Presence in Redis with expiry.** Each user has a sorted set of their open sockets scored by an
  expiry that every node refreshes for its own sockets. Lua scripts detect the first socket opened and
  the last socket closed and broadcast the transition. A node that crashes announces nothing; its
  sockets expire, and every gateway periodically re-reads the presence of the people its sockets
  watch and pushes only differences. Presence degrades to "offline" if Redis is down.
- **Explicit, authorised watch lists.** A socket declares the servers and people it cares about
  (`watch`). The gateway keeps only servers the user belongs to and people they may see (friends, server
  mates, direct message partners), so presence never leaks to strangers. Removal from a server also
  removes it from the socket's watch list.
- **Typing is ephemeral.** Only for subscribed channels, throttled per socket and channel, never stored,
  not echoed to the typist; clients hide it after a few seconds or when that person's message arrives.
- **Activity for unread badges.** For server channels one `relay:activity` message per new message
  reaches the sockets watching that server (instead of a hint per member); clients refetch their unread
  counts, debounced. Direct messages keep using per-user hints.

## Consequences

- Badges are eventually consistent (hint or activity, then a REST read) but never wrong after the read.
- Presence is approximate by design: up to the expiry (60 s) for crashed nodes.
- Watching is per socket and bounded (200 servers, 200 people).
- Unread queries scan messages after the read position per channel, capped at 100; acceptable for the
  demo, a denormalised per-channel counter keyed by sequence would replace it at scale.
