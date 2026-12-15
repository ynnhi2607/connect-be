package com.connect.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserProfile(
        UUID id,
        String email,
        String displayName,
        boolean hasPassword,
        List<LinkedIdentity> identities,
        Instant createdAt) {

    public record LinkedIdentity(String provider, Instant linkedAt) {
    }
}
