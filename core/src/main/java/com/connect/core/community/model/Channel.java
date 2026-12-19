package com.connect.core.community.model;

import com.connect.core.community.ChannelKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "channels")
public class Channel {

    public static final int NAME_MAX = 100;
    private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9_-]{1," + NAME_MAX + "}");

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Null for direct messages. */
    @Column(name = "server_id", updatable = false)
    private UUID serverId;

    /** Null for 1:1 direct messages and unnamed group DMs. */
    @Column(length = NAME_MAX)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private ChannelKind kind;

    @Column(nullable = false)
    private int position;

    /** Advanced only by SQL under a row lock (phase 1b); JPA must never write it back. */
    @Column(name = "event_head", nullable = false, insertable = false, updatable = false)
    private long eventHead;

    /** Group DMs only: who may remove participants. */
    @Column(name = "owner_id")
    private UUID ownerId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Channel() {
        // for JPA
    }

    public Channel(UUID serverId, String normalizedName, ChannelKind kind, int position, Instant now) {
        this.serverId = serverId;
        this.name = normalizedName;
        this.kind = kind;
        this.position = position;
        this.createdAt = now;
    }

    /**
     * Discord-style channel names: lower case, spaces become dashes, only {@code a-z 0-9 _ -}.
     *
     * @return the normalized name, or empty if nothing valid remains
     */
    public static Optional<String> normalizeName(String raw) {
        String name = raw.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-").replaceAll("-{2,}", "-");
        return VALID_NAME.matcher(name).matches() ? Optional.of(name) : Optional.empty();
    }

    /** A direct message channel (no server). */
    public static Channel direct(ChannelKind kind, String name, UUID ownerId, Instant now) {
        if (!kind.isDirect()) {
            throw new IllegalArgumentException("Not a direct message kind: " + kind);
        }
        Channel channel = new Channel(null, name, kind, 0, now);
        channel.ownerId = ownerId;
        return channel;
    }

    public void transferOwnership(UUID newOwnerId) {
        this.ownerId = newOwnerId;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void rename(String normalizedName) {
        this.name = normalizedName;
    }

    public UUID getId() {
        return id;
    }

    public UUID getServerId() {
        return serverId;
    }

    public String getName() {
        return name;
    }

    public ChannelKind getKind() {
        return kind;
    }

    public int getPosition() {
        return position;
    }

    public long getEventHead() {
        return eventHead;
    }
}
