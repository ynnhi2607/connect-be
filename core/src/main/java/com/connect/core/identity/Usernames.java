package com.connect.core.identity;

import com.connect.core.identity.exception.IdentityException;
import com.connect.core.identity.repository.UserRepository;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Usernames: the unique, public handle people use to find each other ({@code a-z 0-9 _ .}, 2-32 chars).
 * New accounts get one derived from the display name plus a random suffix; users can change it.
 */
@Component
class Usernames {

    static final int MIN = 2;
    static final int MAX = 32;
    private static final Pattern VALID = Pattern.compile("[a-z0-9_.]{" + MIN + "," + MAX + "}");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final int ATTEMPTS = 8;

    private final UserRepository users;
    private final SecureRandom random = new SecureRandom();

    Usernames(UserRepository users) {
        this.users = users;
    }

    /** Lower-cases and trims; empty if the result is not a valid username. */
    static Optional<String> normalize(String raw) {
        String value = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (value.startsWith("@")) {
            value = value.substring(1);
        }
        return VALID.matcher(value).matches() ? Optional.of(value) : Optional.empty();
    }

    String require(String raw) {
        return normalize(raw).orElseThrow(IdentityException::invalidUsername);
    }

    /**
     * A free username derived from {@code displayName} ("Nguyễn Văn A" -> "nguyenvana1234"). Uniqueness is
     * finally enforced by the database constraint; this only makes collisions unlikely.
     */
    String generate(String displayName) {
        String base = slug(displayName);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            String candidate = base + (1000 + random.nextInt(9000));
            if (!users.existsByUsername(candidate)) {
                return candidate;
            }
        }
        return base + "_" + Long.toString(random.nextLong() & Long.MAX_VALUE, 36);
    }

    private static String slug(String displayName) {
        String ascii = DIACRITICS.matcher(Normalizer.normalize(displayName, Normalizer.Form.NFD)).replaceAll("")
                .replace('đ', 'd').replace('Đ', 'd');
        String slug = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.]", "");
        if (slug.length() < MIN) {
            slug = "user";
        }
        return slug.length() > 18 ? slug.substring(0, 18) : slug;
    }
}
