package com.connect.identity.security;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param frontendUrl        where the browser lands after an external login (success or failure)
 * @param corsAllowedOrigins exact origins allowed to call the API cross-origin; empty when the SPA is
 *                           served from the same origin through the reverse proxy
 * @param secureCookies      mark session and CSRF cookies {@code Secure}; must be true behind TLS
 */
@Validated
@ConfigurationProperties("app.security")
public record AppSecurityProperties(
        @DefaultValue("http://localhost:5173") URI frontendUrl,
        @DefaultValue List<String> corsAllowedOrigins,
        @DefaultValue("false") boolean secureCookies) {
}
