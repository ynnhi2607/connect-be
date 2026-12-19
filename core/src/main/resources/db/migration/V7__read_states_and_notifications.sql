-- Phase 4b: read state per user and channel, and mention notifications.

-- How far a user has read a channel. Monotonic (only moves forward) and capped by the channel head;
-- unread counts are derived from the message log, never kept as increment-only counters that would
-- double on replay.
CREATE TABLE read_states (
    user_id       uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    channel_id    uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    last_read_seq bigint      NOT NULL,
    updated_at    timestamptz NOT NULL,
    PRIMARY KEY (user_id, channel_id),
    CONSTRAINT read_states_seq_non_negative CHECK (last_read_seq >= 0)
);

-- Built by the "notifications" stream consumer. UNIQUE(user, event, kind) plus the consumer inbox make
-- a redelivered event harmless. A notification counts as read when read_at is set or the user's read
-- state passed its sequence.
CREATE TABLE notifications (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    event_id   uuid        NOT NULL,
    kind       varchar(16) NOT NULL,
    channel_id uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    message_id uuid        NOT NULL,
    seq        bigint      NOT NULL,
    actor_id   uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    read_at    timestamptz,
    CONSTRAINT notifications_once UNIQUE (user_id, event_id, kind),
    CONSTRAINT notifications_kind_valid CHECK (kind IN ('MENTION'))
);

-- The inbox list, newest first (ids are UUIDv7, so id order is creation order).
CREATE INDEX notifications_user_idx ON notifications (user_id, id DESC);
-- Unread mention counts per channel.
CREATE INDEX notifications_unread_idx ON notifications (user_id, channel_id, seq) WHERE read_at IS NULL;
