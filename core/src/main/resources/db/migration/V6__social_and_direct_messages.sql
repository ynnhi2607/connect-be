-- Phase 4a: usernames, relationships (friends, requests, blocks) and direct message channels.

-- Usernames: unique public handle used to find people (display names are not unique).
ALTER TABLE users ADD COLUMN username varchar(32);

-- Backfill: a slug of the display name plus the random tail of the (UUIDv7) id, unique in practice;
-- the unique constraint below would stop the migration rather than allow a duplicate.
UPDATE users SET username =
    left(CASE WHEN length(regexp_replace(lower(display_name), '[^a-z0-9_.]', '', 'g')) >= 2
              THEN regexp_replace(lower(display_name), '[^a-z0-9_.]', '', 'g')
              ELSE 'user' END, 19)
    || '_' || right(replace(id::text, '-', ''), 12);

ALTER TABLE users
    ALTER COLUMN username SET NOT NULL,
    ADD CONSTRAINT users_username_key UNIQUE (username),
    ADD CONSTRAINT users_username_format CHECK (username ~ '^[a-z0-9_.]{2,32}$');

-- Pending friend requests, one row per direction. Both directions existing at once is resolved by the
-- service (which serialises each pair with an advisory lock) into a friendship.
CREATE TABLE friend_requests (
    sender_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    recipient_id uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at   timestamptz NOT NULL,
    PRIMARY KEY (sender_id, recipient_id),
    CONSTRAINT friend_requests_not_self CHECK (sender_id <> recipient_id)
);

CREATE INDEX friend_requests_recipient_idx ON friend_requests (recipient_id, created_at);

-- Friendship is symmetric: stored once per pair in canonical order (user_low < user_high).
CREATE TABLE friendships (
    user_low   uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    user_high  uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (user_low, user_high),
    CONSTRAINT friendships_canonical CHECK (user_low < user_high)
);

CREATE INDEX friendships_high_idx ON friendships (user_high, user_low);

-- Blocks are directional; either direction stops requests and 1:1 direct messages between the pair.
CREATE TABLE blocks (
    blocker_id uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    blocked_id uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT blocks_not_self CHECK (blocker_id <> blocked_id)
);

CREATE INDEX blocks_blocked_idx ON blocks (blocked_id, blocker_id);

-- Direct messages are channels without a server, so they reuse the event sequence, outbox, realtime
-- delivery and catch-up unchanged. Access comes from channel_participants instead of server_members.
ALTER TABLE channels
    ALTER COLUMN server_id DROP NOT NULL,
    ALTER COLUMN name DROP NOT NULL,
    ADD COLUMN owner_id uuid REFERENCES users (id) ON DELETE SET NULL,
    DROP CONSTRAINT channels_kind_valid,
    DROP CONSTRAINT channels_name_format,
    ADD CONSTRAINT channels_kind_valid CHECK (kind IN ('TEXT', 'DM', 'GROUP_DM')),
    ADD CONSTRAINT channels_shape CHECK (
        (kind = 'TEXT' AND server_id IS NOT NULL AND name ~ '^[a-z0-9_-]{1,100}$')
        OR (kind = 'DM' AND server_id IS NULL AND name IS NULL)
        OR (kind = 'GROUP_DM' AND server_id IS NULL AND (name IS NULL OR btrim(name) <> '')));

CREATE TABLE channel_participants (
    channel_id uuid        NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    joined_at  timestamptz NOT NULL,
    PRIMARY KEY (channel_id, user_id)
);

-- "My direct messages" list.
CREATE INDEX channel_participants_user_idx ON channel_participants (user_id, channel_id);

-- At most one 1:1 conversation per pair (canonical order).
CREATE TABLE direct_pairs (
    user_low   uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    user_high  uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    channel_id uuid NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    PRIMARY KEY (user_low, user_high),
    CONSTRAINT direct_pairs_channel_key UNIQUE (channel_id),
    CONSTRAINT direct_pairs_canonical CHECK (user_low < user_high)
);
