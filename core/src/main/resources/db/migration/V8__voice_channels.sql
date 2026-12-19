-- Phase 5b: voice channels. Same naming rules as text channels; their media runs through the LiveKit SFU,
-- the database only knows that they exist and who may join (server members).
ALTER TABLE channels
    DROP CONSTRAINT channels_kind_valid,
    DROP CONSTRAINT channels_shape,
    ADD CONSTRAINT channels_kind_valid CHECK (kind IN ('TEXT', 'VOICE', 'DM', 'GROUP_DM')),
    ADD CONSTRAINT channels_shape CHECK (
        (kind IN ('TEXT', 'VOICE') AND server_id IS NOT NULL AND name ~ '^[a-z0-9_-]{1,100}$')
        OR (kind = 'DM' AND server_id IS NULL AND name IS NULL)
        OR (kind = 'GROUP_DM' AND server_id IS NULL AND (name IS NULL OR btrim(name) <> '')));
