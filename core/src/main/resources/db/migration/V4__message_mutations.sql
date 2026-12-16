-- Edits, tombstones and reactions. Each of them is a durable channel event with its own sequence.

-- Deleting a message erases its content: the row stays as a tombstone so history and the event log
-- keep their positions, but the body is emptied.
ALTER TABLE messages DROP CONSTRAINT messages_body_length;
ALTER TABLE messages ADD CONSTRAINT messages_body_by_state CHECK (
    (deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 4000)
    OR (deleted_at IS NOT NULL AND body = ''));

CREATE TABLE reactions (
    message_id uuid        NOT NULL REFERENCES messages (id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    emoji      varchar(64) NOT NULL,
    created_at timestamptz NOT NULL,
    -- Desired-state semantics: a user has a given reaction or not; adding twice cannot duplicate it.
    PRIMARY KEY (message_id, user_id, emoji)
);

-- Aggregation per message for history pages.
CREATE INDEX reactions_message_emoji_idx ON reactions (message_id, emoji);
