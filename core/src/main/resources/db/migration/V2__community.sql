-- Community: servers, membership with roles, text channels and invite links.

CREATE TABLE servers (
    id         uuid         PRIMARY KEY,
    name       varchar(100) NOT NULL,
    owner_id   uuid         NOT NULL REFERENCES users (id),
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT servers_name_not_blank CHECK (btrim(name) <> '')
);

CREATE TABLE server_members (
    server_id uuid        NOT NULL REFERENCES servers (id) ON DELETE CASCADE,
    user_id   uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role      varchar(16) NOT NULL,
    joined_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (server_id, user_id),
    CONSTRAINT server_members_role_valid CHECK (role IN ('OWNER', 'MODERATOR', 'MEMBER'))
);

-- "Servers I belong to" is the hottest community query.
CREATE INDEX server_members_user_idx ON server_members (user_id, server_id);
-- Exactly one owner row per server can exist (the service guarantees there is at least one).
CREATE UNIQUE INDEX server_members_single_owner ON server_members (server_id) WHERE role = 'OWNER';

CREATE TABLE channels (
    id         uuid         PRIMARY KEY,
    server_id  uuid         NOT NULL REFERENCES servers (id) ON DELETE CASCADE,
    name       varchar(100) NOT NULL,
    kind       varchar(16)  NOT NULL DEFAULT 'TEXT',
    position   integer      NOT NULL,
    -- Per-channel event sequence head, advanced under a row lock by every durable channel event
    -- (phase 1b). Never derived from MAX(seq) and never from a database sequence.
    event_head bigint       NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT channels_server_name_key UNIQUE (server_id, name),
    CONSTRAINT channels_name_format CHECK (name ~ '^[a-z0-9_-]{1,100}$'),
    CONSTRAINT channels_kind_valid CHECK (kind IN ('TEXT')),
    CONSTRAINT channels_event_head_non_negative CHECK (event_head >= 0)
);

CREATE INDEX channels_server_position_idx ON channels (server_id, position);

CREATE TABLE invites (
    id         uuid        PRIMARY KEY,
    -- SHA-256 of the random token; the token itself is shown once and never stored.
    token_hash bytea       NOT NULL,
    server_id  uuid        NOT NULL REFERENCES servers (id) ON DELETE CASCADE,
    created_by uuid        NOT NULL REFERENCES users (id),
    expires_at timestamptz NOT NULL,
    max_uses   integer,
    used_count integer     NOT NULL DEFAULT 0,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT invites_token_hash_key UNIQUE (token_hash),
    CONSTRAINT invites_max_uses_positive CHECK (max_uses IS NULL OR max_uses > 0),
    -- Last line of defence against oversubscription, even if application logic were wrong.
    CONSTRAINT invites_used_within_limit CHECK (used_count >= 0 AND (max_uses IS NULL OR used_count <= max_uses))
);

CREATE INDEX invites_server_idx ON invites (server_id, created_at DESC);
