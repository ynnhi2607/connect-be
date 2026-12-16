package com.connect.core.community.repository;

import com.connect.core.community.model.ServerMember;
import com.connect.core.community.model.ServerMemberId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ServerMemberRepository extends JpaRepository<ServerMember, ServerMemberId> {

    List<ServerMember> findByIdServerIdOrderByJoinedAtAscIdUserIdAsc(UUID serverId);

    long countByIdServerId(UUID serverId);

    /**
     * Adds a plain member unless the user already belongs to the server.
     *
     * @return 1 if a membership was created, 0 if it already existed
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            insert into server_members (server_id, user_id, role, joined_at)
            values (:serverId, :userId, 'MEMBER', :now)
            on conflict (server_id, user_id) do nothing""", nativeQuery = true)
    int insertMemberIfAbsent(UUID serverId, UUID userId, Instant now);
}
