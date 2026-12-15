package com.connect.core.identity.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class UserIdentityId implements Serializable {

    @Column(name = "provider", nullable = false, length = 32)
    private String provider;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    protected UserIdentityId() {
        // for JPA
    }

    public UserIdentityId(String provider, String subject) {
        this.provider = Objects.requireNonNull(provider);
        this.subject = Objects.requireNonNull(subject);
    }

    public String getProvider() {
        return provider;
    }

    public String getSubject() {
        return subject;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof UserIdentityId that
                && provider.equals(that.provider)
                && subject.equals(that.subject);
    }

    @Override
    public int hashCode() {
        return Objects.hash(provider, subject);
    }
}
