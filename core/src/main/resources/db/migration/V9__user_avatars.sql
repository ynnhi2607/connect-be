-- Profile pictures. Clients resize to a small square before uploading, so they live in the database:
-- no object storage to run on the single VM, and they are backed up with everything else.
CREATE TABLE user_avatars (
    user_id      uuid        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    content_type varchar(16) NOT NULL,
    image        bytea       NOT NULL,
    updated_at   timestamptz NOT NULL,
    CONSTRAINT user_avatars_content_type CHECK (content_type IN ('image/png', 'image/jpeg', 'image/webp')),
    CONSTRAINT user_avatars_image_size CHECK (octet_length(image) BETWEEN 1 AND 262144)
);
