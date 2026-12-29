package com.connect.core.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserProfile(
        UUID id,
        String email,
        String username,
        String displayName,
        boolean hasPassword,
        List<LinkedIdentity> identities,
        Instant createdAt,
        @Schema(types = {"integer", "null"}, format = "int64",
                description = "Changes whenever the profile picture changes; null when there is none")
        Long avatarVersion) {

    public record LinkedIdentity(String provider, Instant linkedAt) {
    }
}
