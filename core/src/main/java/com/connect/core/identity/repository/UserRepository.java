package com.connect.core.identity.repository;

import com.connect.core.identity.model.User;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** Expects an already normalized email (see {@link User#normalizeEmail(String)}). */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** Expects an already normalized username. */
    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    List<User> findByUsernameIn(Collection<String> usernames);
}
