package com.connect.core.identity.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "users")
public class User {

    public static final int DISPLAY_NAME_MAX = 80;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "display_name", nullable = false, length = DISPLAY_NAME_MAX)
    private String displayName;

    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
        // for JPA
    }

    private User(String email, String displayName, String passwordHash, Instant now) {
        this.email = normalizeEmail(email);
        this.displayName = normalizeDisplayName(displayName);
        this.passwordHash = passwordHash;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static User withPassword(String email, String displayName, String passwordHash, Instant now) {
        return new User(email, displayName, Objects.requireNonNull(passwordHash), now);
    }

    public static User externalOnly(String email, String displayName, Instant now) {
        return new User(email, displayName, null, now);
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    static String normalizeDisplayName(String displayName) {
        String value = displayName.strip();
        return value.length() > DISPLAY_NAME_MAX ? value.substring(0, DISPLAY_NAME_MAX) : value;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public boolean hasPassword() {
        return passwordHash != null;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
