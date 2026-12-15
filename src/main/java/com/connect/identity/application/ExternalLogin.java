package com.connect.identity.application;

/**
 * Verified claims from an external identity provider.
 *
 * @param provider      registration id, e.g. {@code google}
 * @param subject       the provider's stable, never-reassigned user id (OIDC {@code sub})
 * @param email         email claim, may be {@code null}
 * @param emailVerified whether the provider asserts ownership of {@code email}
 * @param displayName   human-readable name, may be {@code null}
 */
public record ExternalLogin(String provider, String subject, String email, boolean emailVerified,
        String displayName) {
}
