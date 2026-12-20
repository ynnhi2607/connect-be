package com.connect.core.community.repository;

import com.connect.core.community.model.Invite;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InviteRepository extends JpaRepository<Invite, UUID> {

    Optional<Invite> findByTokenHash(byte[] tokenHash);

    List<Invite> findByServerIdOrderByCreatedAtDesc(UUID serverId);

    /**
     * Atomically consumes one use if the invite is still valid. Concurrent callers are serialised by
     * the row lock and the predicate is re-evaluated after the lock is acquired (READ COMMITTED), so
     * the last use can be taken by exactly one transaction.
     *
     * @return 1 if a use was consumed, 0 if the invite is revoked, expired or exhausted
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update invites set used_count = used_count + 1
            where id = :inviteId
              and revoked_at is null
              and expires_at > :now
              and (max_uses is null or used_count < max_uses)""", nativeQuery = true)
    int consumeUse(UUID inviteId, Instant now);
}
