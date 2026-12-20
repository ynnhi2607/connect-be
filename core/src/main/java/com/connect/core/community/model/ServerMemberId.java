package com.connect.core.community.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class ServerMemberId implements Serializable {

    @Column(name = "server_id", nullable = false)
    private UUID serverId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    protected ServerMemberId() {
        // for JPA
    }

    public ServerMemberId(UUID serverId, UUID userId) {
        this.serverId = Objects.requireNonNull(serverId);
        this.userId = Objects.requireNonNull(userId);
    }

    public UUID getServerId() {
        return serverId;
    }

    public UUID getUserId() {
        return userId;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ServerMemberId that && serverId.equals(that.serverId) && userId.equals(that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serverId, userId);
    }
}
