package com.connect.core.identity.dto;

import java.time.Instant;

/** A stored profile picture; {@link #version()} changes on every upload and is used for caching. */
public record Avatar(String contentType, byte[] image, Instant updatedAt) {

    public long version() {
        return updatedAt.toEpochMilli();
    }
}
