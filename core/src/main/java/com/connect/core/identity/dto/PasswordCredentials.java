package com.connect.core.identity.dto;

import java.util.UUID;

/** What the web layer needs to verify a password sign-in; never leaves the server. */
public record PasswordCredentials(UUID userId, String email, String passwordHash) {
}
