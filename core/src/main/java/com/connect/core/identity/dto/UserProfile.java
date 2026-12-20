package com.connect.core.identity.dto;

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
        Instant createdAt) {

    public record LinkedIdentity(String provider, Instant linkedAt) {
    }
}
