package com.connect.core.identity.dto;

import java.util.UUID;

/** Public, non-sensitive view of a user, safe to show to other members. */
public record UserSummary(UUID id, String username, String displayName) {
}
