package com.connect.identity.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** Expects an already normalized email (see {@link User#normalizeEmail(String)}). */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);
}
