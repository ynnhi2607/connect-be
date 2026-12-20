package com.connect.api.community;

import com.connect.core.community.ChannelKind;
import com.connect.core.community.ServerRole;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class CommunityRequests {

    private CommunityRequests() {
    }

    record ServerName(@NotBlank @Size(max = 100) String name) {
    }

    record ChannelName(@NotBlank @Size(max = 100) String name) {
    }

    /** @param kind TEXT (default) or VOICE */
    record CreateChannel(@NotBlank @Size(max = 100) String name, ChannelKind kind) {
    }

    record RoleChange(@NotNull ServerRole role) {
    }

    /**
     * @param expiresInHours 1 hour to 30 days
     * @param maxUses        0 for unlimited, otherwise 1 to 1000
     */
    record CreateInvite(
            @Min(1) @Max(720) int expiresInHours,
            @Min(0) @Max(1000) int maxUses) {
    }
}
