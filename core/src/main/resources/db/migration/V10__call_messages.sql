-- Call history in direct messages: when a 1:1 call ends the server posts a CALL message with its outcome
-- (and duration when it was answered). The body keeps a readable summary for previews and inboxes.
ALTER TABLE messages
    ADD COLUMN kind                  varchar(8)  NOT NULL DEFAULT 'TEXT',
    ADD COLUMN call_outcome          varchar(16),
    ADD COLUMN call_video            boolean,
    ADD COLUMN call_duration_seconds integer,
    ADD CONSTRAINT messages_kind CHECK (kind IN ('TEXT', 'CALL')),
    ADD CONSTRAINT messages_call_fields CHECK (
        (kind = 'TEXT' AND call_outcome IS NULL AND call_video IS NULL AND call_duration_seconds IS NULL)
        OR (kind = 'CALL' AND call_outcome IN ('COMPLETED', 'MISSED', 'DECLINED') AND call_video IS NOT NULL
            AND (call_duration_seconds IS NULL OR call_duration_seconds >= 0)));
