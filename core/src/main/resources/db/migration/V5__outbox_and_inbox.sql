-- Event streaming (phase 3): transactional outbox, consumer inbox and the first stream projection.

-- One row per channel event, inserted in the same transaction as the event while the channel row is
-- locked, so for any one channel the id order equals the commit order. The relay publishes pending
-- rows in id order and marks them afterwards (at least once: a crash between ack and mark republishes).
CREATE TABLE outbox (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        uuid        NOT NULL REFERENCES channel_events (event_id) ON DELETE CASCADE,
    channel_id      uuid        NOT NULL,
    seq             bigint      NOT NULL,
    attempts        integer     NOT NULL DEFAULT 0,
    next_attempt_at timestamptz,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    published_at    timestamptz,
    CONSTRAINT outbox_event_id_key UNIQUE (event_id)
);

-- The relay's scan: pending rows in id order. Stays small because published rows are excluded.
CREATE INDEX outbox_pending_idx ON outbox (id) WHERE published_at IS NULL;
-- Retention purge of published rows.
CREATE INDEX outbox_published_at_idx ON outbox (published_at) WHERE published_at IS NOT NULL;

-- Consumer-side deduplication: a side effect and its inbox row commit together, so a redelivered event
-- (relay retry, consumer crash before the offset commit) is recognised and skipped. No foreign key:
-- records outlive deleted channels. Cleanup policy: keep longer than the longest replay window.
CREATE TABLE consumer_inbox (
    consumer_name varchar(64) NOT NULL,
    event_id      uuid        NOT NULL,
    processed_at  timestamptz NOT NULL,
    PRIMARY KEY (consumer_name, event_id)
);

-- Read model built from the stream (consumer "activity"): per-channel message count and last activity.
-- Feeds unread badges and channel ordering in phase 4. Increments are not idempotent on their own,
-- which is exactly why the inbox exists.
CREATE TABLE channel_activity (
    channel_id      uuid        PRIMARY KEY REFERENCES channels (id) ON DELETE CASCADE,
    message_count   bigint      NOT NULL DEFAULT 0,
    last_message_at timestamptz,
    last_seq        bigint      NOT NULL DEFAULT 0,
    CONSTRAINT channel_activity_count_non_negative CHECK (message_count >= 0)
);
