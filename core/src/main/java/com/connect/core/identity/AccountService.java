package com.connect.core.identity;

import com.connect.core.identity.dto.PasswordCredentials;
import com.connect.core.identity.dto.UserProfile;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.identity.exception.IdentityException;
import com.connect.core.identity.model.User;
import com.connect.core.identity.repository.AvatarRepository;
import com.connect.core.identity.repository.UserIdentityRepository;
import com.connect.core.identity.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    /** BCrypt only uses the first 72 bytes; longer inputs are rejected rather than silently truncated. */
    public static final int PASSWORD_MAX_BYTES = 72;

    private final UserRepository users;
    private final UserIdentityRepository identities;
    private final PasswordEncoder passwordEncoder;
    private final Usernames usernames;
    private final AvatarRepository avatars;
    private final Clock clock;

    public AccountService(UserRepository users, UserIdentityRepository identities, PasswordEncoder passwordEncoder,
            Usernames usernames, AvatarRepository avatars, Clock clock) {
        this.users = users;
        this.identities = identities;
        this.passwordEncoder = passwordEncoder;
        this.usernames = usernames;
        this.avatars = avatars;
        this.clock = clock;
    }

    /**
     * Creates a password account and returns its id. Uniqueness is enforced by the database constraint,
     * so two concurrent registrations for the same email yield exactly one account and one
     * {@code email_taken} conflict.
     */
    @Transactional
    public UUID register(String email, String displayName, String rawPassword) {
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
            throw IdentityException.passwordTooLong();
        }
        String normalizedEmail = User.normalizeEmail(email);
        if (users.existsByEmail(normalizedEmail)) {
            throw IdentityException.emailTaken();
        }
        User user = User.withPassword(normalizedEmail, usernames.generate(displayName), displayName,
                passwordEncoder.encode(rawPassword), clock.instant());
        try {
            return users.saveAndFlush(user).getId();
        } catch (DataIntegrityViolationException raceLost) {
            throw violates(raceLost, "users_username_key")
                    ? IdentityException.usernameTaken()
                    : IdentityException.emailTaken();
        }
    }

    /**
     * Changes the caller's username. A concurrent claim of the same name is decided by the unique
     * constraint; the loser gets {@code username_taken}.
     */
    @Transactional
    public UserProfile changeUsername(UUID userId, String rawUsername) {
        String username = usernames.require(rawUsername);
        User user = users.findById(userId).orElseThrow(IdentityException::userNotFound);
        if (!username.equals(user.getUsername())) {
            if (users.existsByUsername(username)) {
                throw IdentityException.usernameTaken();
            }
            user.changeUsername(username, clock.instant());
            try {
                users.saveAndFlush(user);
            } catch (DataIntegrityViolationException raceLost) {
                throw IdentityException.usernameTaken();
            }
        }
        return profile(userId);
    }

    /**
     * Renames the user. Names are read live wherever they are shown (messages, members, friends), so
     * nothing else needs updating; open realtime connections pick the new name up when they reconnect.
     */
    @Transactional
    public UserProfile changeDisplayName(UUID userId, String rawDisplayName) {
        String displayName = rawDisplayName.strip();
        User user = users.findById(userId).orElseThrow(IdentityException::userNotFound);
        if (!displayName.equals(user.getDisplayName())) {
            user.changeDisplayName(displayName, clock.instant());
            users.saveAndFlush(user);
        }
        return profile(userId);
    }

    /** Resolves a username typed by someone (with or without a leading {@code @}). */
    @Transactional(readOnly = true)
    public Optional<UserSummary> findByUsername(String rawUsername) {
        return Usernames.normalize(rawUsername)
                .flatMap(users::findByUsername)
                .map(user -> new UserSummary(user.getId(), user.getUsername(), user.getDisplayName()));
    }

    /** Resolves already normalised usernames (e.g. parsed {@code @mentions}); unknown ones are omitted. */
    @Transactional(readOnly = true)
    public Map<String, UUID> idsByUsernames(Collection<String> usernames) {
        if (usernames.isEmpty()) {
            return Map.of();
        }
        return users.findByUsernameIn(Set.copyOf(usernames)).stream()
                .collect(Collectors.toUnmodifiableMap(User::getUsername, User::getId));
    }

    static boolean violates(DataIntegrityViolationException failure, String constraint) {
        String message = failure.getMostSpecificCause().getMessage();
        return message != null && message.contains(constraint);
    }

    /**
     * Stored credentials for password sign-in. Empty for unknown emails and for accounts that only sign
     * in through an external identity.
     */
    @Transactional(readOnly = true)
    public Optional<PasswordCredentials> passwordCredentials(String email) {
        return users.findByEmail(User.normalizeEmail(email))
                .filter(User::hasPassword)
                .map(user -> new PasswordCredentials(user.getId(), user.getEmail(), user.getPasswordHash()));
    }

    /** Display names for other modules (member lists, message authors). Unknown ids are omitted. */
    @Transactional(readOnly = true)
    public Map<UUID, UserSummary> summaries(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return users.findAllById(Set.copyOf(userIds)).stream()
                .collect(Collectors.toUnmodifiableMap(User::getId,
                        user -> new UserSummary(user.getId(), user.getUsername(), user.getDisplayName())));
    }

    @Transactional(readOnly = true)
    public UserProfile profile(UUID userId) {
        User user = users.findById(userId).orElseThrow(IdentityException::userNotFound);
        var linked = identities.findByUserIdOrderByLinkedAt(userId).stream()
                .map(identity -> new UserProfile.LinkedIdentity(identity.getProvider(), identity.getLinkedAt()))
                .toList();
        return new UserProfile(user.getId(), user.getEmail(), user.getUsername(), user.getDisplayName(),
                user.hasPassword(), linked, user.getCreatedAt(), avatars.version(userId).orElse(null));
    }

    /** Removes an external identity unless it is the user's last way to sign in. */
    @Transactional
    public void unlink(UUID userId, String provider) {
        User user = users.findById(userId).orElseThrow(IdentityException::userNotFound);
        var linked = identities.findByUserIdOrderByLinkedAt(userId);
        if (linked.stream().noneMatch(identity -> identity.getProvider().equals(provider))) {
            throw IdentityException.notLinked();
        }
        if (!user.hasPassword() && linked.size() == 1) {
            throw IdentityException.lastSignInMethod();
        }
        identities.deleteByUserIdAndProvider(userId, provider);
    }
}
