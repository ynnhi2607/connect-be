package com.connect.core.community.model;

import com.connect.core.community.ServerRole;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "server_members")
public class ServerMember {

    @EmbeddedId
    private ServerMemberId id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ServerRole role;

    @Column(name = "joined_at", nullable = false, updatable = false)
    private Instant joinedAt;

    protected ServerMember() {
        // for JPA
    }

    public ServerMember(UUID serverId, UUID userId, ServerRole role, Instant joinedAt) {
        this.id = new ServerMemberId(serverId, userId);
        this.role = role;
        this.joinedAt = joinedAt;
    }

    public void changeRole(ServerRole newRole) {
        this.role = newRole;
    }

    public UUID getServerId() {
        return id.getServerId();
    }

    public UUID getUserId() {
        return id.getUserId();
    }

    public ServerRole getRole() {
        return role;
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }
}
