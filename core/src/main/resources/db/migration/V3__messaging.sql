-- Messaging: the message projection, the per-channel event log and idempotent command results.
-- Every durable channel change advances channels.event_head under a row lock and writes exactly one
-- channel_events row with that sequence number, in the same transaction as the change itself.

CREATE TABLE messages (
    id          uuid        PRIMARY KEY,
    channel_id  uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    author_id   uuid        NOT NULL REFERENCES users (id),
    created_seq bigint      NOT NULL,
    body        text        NOT NULL,
    version     integer     NOT NULL DEFAULT 1,
    created_at  timestamptz NOT NULL,
    edited_at   timestamptz,
    deleted_at  timestamptz,
    -- Also the index for keyset history: WHERE channel_id = ? AND created_seq < ? ORDER BY created_seq DESC.
    CONSTRAINT messages_channel_seq_key UNIQUE (channel_id, created_seq),
    CONSTRAINT messages_body_length CHECK (char_length(body) BETWEEN 1 AND 4000),
    CONSTRAINT messages_seq_positive CHECK (created_seq > 0),
    CONSTRAINT messages_version_positive CHECK (version > 0)
);

CREATE TABLE channel_events (
    channel_id uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    seq        bigint      NOT NULL,
    event_id   uuid        NOT NULL,
    type       varchar(64) NOT NULL,
    actor_id   uuid        NOT NULL,
    payload    jsonb       NOT NULL,
    created_at timestamptz NOT NULL,
    -- Contiguous per channel; the primary key also serves "events after seq X" catch-up reads.
    PRIMARY KEY (channel_id, seq),
    CONSTRAINT channel_events_event_id_key UNIQUE (event_id),
    CONSTRAINT channel_events_seq_positive CHECK (seq > 0)
);

-- Idempotency records: a command id is scoped to (channel, actor). The stored result is returned
-- verbatim on retries; a different request under the same id is rejected.
CREATE TABLE commands (
    channel_id   uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    actor_id     uuid        NOT NULL,
    command_id   uuid        NOT NULL,
    request_hash bytea       NOT NULL,
    result       jsonb       NOT NULL,
    created_at   timestamptz NOT NULL,
    PRIMARY KEY (channel_id, actor_id, command_id)
);

COMMENT ON TABLE commands IS
    'Kept for the whole retry window; unlimited in the demo. Cleanup policy: delete rows older than the documented retry window.';
