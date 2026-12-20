# ADR-0011: Voice channels through a LiveKit SFU

- Status: accepted
- Date: 2026-12-20

## Context

Servers need voice channels for many people at once, with screen sharing. Peer-to-peer (as for 1:1
calls) does not scale beyond a few people: each participant would upload their stream to every other
participant. Membership rules must hold: only members of the server may join, and removing a member
must take them out of voice immediately.

## Decision

- **A selective forwarding unit (SFU): LiveKit.** Each participant uploads once; the SFU forwards
  streams (with simulcast/dynacast). LiveKit is open source, can be self-hosted or used as LiveKit
  Cloud with the same tokens, and has maintained browser SDKs. We use its standard protocol; no custom
  media code.
- **The backend authorises, LiveKit carries media.** `POST /channels/{id}/voice/token` checks
  membership and returns a LiveKit access token: a JWT (HS256, API secret) scoped to one room
  (`voice:<serverId>:<channelId>`) and one identity (the user id), valid for 5 minutes, may publish and
  subscribe but not send data messages. Tokens are signed by our code (no SDK dependency); an interop
  test checks them against a real LiveKit server.
- **Revocation is pushed and audited.** LiveKit only checks tokens at join time, so after a revocation
  commits the backend calls the room service: `RemoveParticipant` for a removed member (in every room
  of that server), `DeleteRoom` for a deleted channel or server. A periodic audit lists occupied rooms
  and removes anyone who is not (or no longer) a member, covering failed calls and rejoins with a still
  valid token. Room names carry the server and channel, so this needs no extra state.
- **Who is in a channel** comes from LiveKit (`GET /servers/{id}/voice-states`, polled by clients);
  the client in a room uses LiveKit's own live participant list.
- **Voice channels are channels** (`kind = VOICE`) without messages: sending to one is refused, and a
  server always keeps at least one text channel.
- **Optional by configuration.** Without LiveKit credentials voice is disabled: joining answers 503
  `voice_unavailable` and voice states are empty; nothing else is affected.

## Consequences

- Media bandwidth and CPU belong to the SFU, not the API nodes; the SFU needs UDP ports and memory.
  On the production 1 GB VM a self-hosted LiveKit does not fit next to the current stack, so production
  uses either LiveKit Cloud or a separate host (decided at deployment time; only configuration).
- Revocation latency: immediate when the room service call succeeds, otherwise one audit interval
  (30 s). Media already received cannot be recalled.
- Presence of voice participants is eventually consistent in other clients (polling).
