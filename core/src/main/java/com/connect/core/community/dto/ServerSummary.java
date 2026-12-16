package com.connect.core.community.dto;

import com.connect.core.community.ServerRole;
import java.time.Instant;
import java.util.UUID;

/** A server in the caller's server list. */
public record ServerSummary(UUID id, String name, ServerRole myRole, Instant joinedAt) {
}
