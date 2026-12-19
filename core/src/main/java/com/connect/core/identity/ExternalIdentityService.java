package com.connect.core.identity;

import com.connect.core.identity.dto.ExternalLogin;
import com.connect.core.identity.exception.IdentityException;
import com.connect.core.identity.model.User;
import com.connect.core.identity.model.UserIdentity;
import com.connect.core.identity.model.UserIdentityId;
import com.connect.core.identity.repository.UserIdentityRepository;
import com.connect.core.identity.repository.UserRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Maps a verified external login to a local user. Identities are matched by provider subject only;
 * email is used solely to create new accounts and to detect (not merge) collisions. See ADR-0004.
 */
@Service
public class ExternalIdentityService {

    private final UserRepository users;
    private final UserIdentityRepository identities;
    private final Usernames usernames;
    private final Clock clock;

    public ExternalIdentityService(UserRepository users, UserIdentityRepository identities, Usernames usernames,
            Clock clock) {
        this.users = users;
        this.identities = identities;
        this.usernames = usernames;
        this.clock = clock;
    }

    /** Sign-in or sign-up through an external provider; returns the local user id. */
    @Transactional
    public UUID signIn(ExternalLogin login) {
        var key = new UserIdentityId(login.provider(), login.subject());
        var existing = identities.findById(key);
        if (existing.isPresent()) {
            return users.findById(existing.get().getUserId()).orElseThrow(IdentityException::userNotFound).getId();
        }
        if (login.email() == null || !login.emailVerified()) {
            throw IdentityException.emailNotVerified();
        }
        String email = User.normalizeEmail(login.email());
        if (users.existsByEmail(email)) {
            throw IdentityException.linkRequired();
        }
        String displayName = login.displayName() == null || login.displayName().isBlank()
                ? email.substring(0, email.indexOf('@'))
                : login.displayName();
        User user = users.saveAndFlush(
                User.externalOnly(email, usernames.generate(displayName), displayName, clock.instant()));
        identities.saveAndFlush(new UserIdentity(key, user.getId(), email, clock.instant()));
        return user.getId();
    }

    /** Links an external identity to an already authenticated user who explicitly asked for it. */
    @Transactional
    public UUID link(UUID userId, ExternalLogin login) {
        User user = users.findById(userId).orElseThrow(IdentityException::userNotFound);
        var key = new UserIdentityId(login.provider(), login.subject());
        var existing = identities.findById(key);
        if (existing.isPresent()) {
            if (existing.get().getUserId().equals(userId)) {
                return user.getId();
            }
            throw IdentityException.linkedToAnotherUser();
        }
        if (identities.existsByUserIdAndIdProvider(userId, login.provider())) {
            throw IdentityException.providerAlreadyLinked();
        }
        String email = login.email() == null ? null : User.normalizeEmail(login.email());
        identities.saveAndFlush(new UserIdentity(key, userId, email, clock.instant()));
        return user.getId();
    }
}
