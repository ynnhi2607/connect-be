package com.connect.core.identity.repository;

import com.connect.core.identity.model.UserIdentity;
import com.connect.core.identity.model.UserIdentityId;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserIdentityRepository extends JpaRepository<UserIdentity, UserIdentityId> {

    List<UserIdentity> findByUserIdOrderByLinkedAt(UUID userId);

    boolean existsByUserIdAndIdProvider(UUID userId, String provider);

    @Modifying
    @Query("delete from UserIdentity i where i.userId = :userId and i.id.provider = :provider")
    int deleteByUserIdAndProvider(UUID userId, String provider);
}
