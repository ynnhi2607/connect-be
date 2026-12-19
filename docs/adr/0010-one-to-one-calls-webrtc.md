# ADR-0010: One-to-one calls with plain WebRTC

- Status: accepted
- Date: 2026-12-20

## Context

Users want voice and video calls in their direct messages. Media must not pass through the 1 GB VM in
the normal case, calls must work between people behind NATs, and the same rules as messaging apply:
only participants of the conversation, never across a block. Group calls and voice channels (many
participants) are a different problem, solved with an SFU in phase 5b.

## Decision

- **Peer-to-peer media, server-side signalling.** Browsers exchange SDP offers/answers and ICE candidates
  through the existing gateway socket (`call.*` frames, see `contracts/asyncapi.yaml`); media flows
  directly between them. No separate signalling service, no third-party SDK.
- **Fixed roles, simple negotiation.** The caller sends the offer once the callee accepted, the callee
  answers; candidates trickle both ways and are queued until the remote description exists.
- **Call state in Redis, transitions in Lua.** A call hash plus a per-user lock (`call:user:{id}`):
  starting fails if either person is already in a call (`busy`); the first socket to accept wins and the
  callee's other sockets stop ringing; hang-up, decline, ring timeout and a party's socket closing all go
  through one "end once" script. Keys expire, so a crashed node cannot leave anyone busy.
- **Routing to sockets, not users.** Signalling frames carry the target user and socket id over
  `relay:calls`; every gateway delivers to its matching socket. Caller and callee may be on different
  nodes. SDP/ICE only ever reach the two sockets in the call.
- **Authorisation** in `DirectMessageService.callPeer`: a 1:1 conversation, a participant, and no block in
  either direction. Starting calls is rate limited per user; payloads are size limited.
- **NAT traversal with coturn.** STUN for address discovery; TURN (coturn, `use-auth-secret`) as relay
  fallback. The backend derives per-user credentials valid for one hour
  (`username = <expiry>:<userId>`, `password = base64(HMAC-SHA1(secret, username))`), so the shared
  secret never reaches a browser. coturn runs with host networking, a small relay port range and refuses
  to relay into private address ranges.

## Consequences

- Media quality and cost do not depend on the backend; TURN is used only when direct paths fail, and its
  bandwidth is the VM's.
- If a node crashes mid-call, the media keeps flowing peer to peer but the call state expires; signalling
  for renegotiation is not supported in 5a (calls do not survive a socket reconnect).
- Calls are not recorded in the conversation history yet.
