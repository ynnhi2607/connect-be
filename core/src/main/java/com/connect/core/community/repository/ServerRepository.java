package com.connect.core.community.repository;

import com.connect.core.community.dto.ServerSummary;
import com.connect.core.community.model.Server;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ServerRepository extends JpaRepository<Server, UUID> {

    @Query("""
            select new com.connect.core.community.dto.ServerSummary(s.id, s.name, m.role, m.joinedAt)
            from Server s join ServerMember m on m.id.serverId = s.id
            where m.id.userId = :userId
            order by m.joinedAt, s.id""")
    List<ServerSummary> findSummariesForMember(UUID userId);

    /** Row lock serialising structural changes to one server (e.g. deleting its channels). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s.id from Server s where s.id = :serverId")
    Optional<UUID> lockById(UUID serverId);
}
