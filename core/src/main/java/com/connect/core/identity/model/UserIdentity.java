package com.connect.core.identity.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A link between a local user and an external identity provider's stable subject. */
@Entity
@Table(name = "user_identities")
public class UserIdentity {

    @EmbeddedId
    private UserIdentityId id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "email_at_link", length = 254)
    private String emailAtLink;

    @Column(name = "linked_at", nullable = false, updatable = false)
    private Instant linkedAt;

    protected UserIdentity() {
        // for JPA
    }

    public UserIdentity(UserIdentityId id, UUID userId, String emailAtLink, Instant linkedAt) {
        this.id = id;
        this.userId = userId;
        this.emailAtLink = emailAtLink;
        this.linkedAt = linkedAt;
    }

    public UserIdentityId getId() {
        return id;
    }

    public String getProvider() {
        return id.getProvider();
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getLinkedAt() {
        return linkedAt;
    }
}
