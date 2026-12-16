package com.connect.core.community.dto;

import com.connect.core.community.ServerRole;
import java.time.Instant;
import java.util.UUID;

public record MemberView(UUID userId, String displayName, ServerRole role, Instant joinedAt) {
}
