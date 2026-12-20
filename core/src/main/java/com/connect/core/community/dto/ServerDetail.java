package com.connect.core.community.dto;

import com.connect.core.community.ServerRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ServerDetail(
        UUID id,
        String name,
        UUID ownerId,
        ServerRole myRole,
        long memberCount,
        List<ChannelView> channels,
        Instant createdAt) {
}
