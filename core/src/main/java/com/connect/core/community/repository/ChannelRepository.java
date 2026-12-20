package com.connect.core.community.repository;

import com.connect.core.community.ChannelKind;
import com.connect.core.community.model.Channel;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChannelRepository extends JpaRepository<Channel, UUID> {

    List<Channel> findByServerIdOrderByPositionAscIdAsc(UUID serverId);

    boolean existsByServerIdAndName(UUID serverId, String name);

    long countByServerId(UUID serverId);

    long countByServerIdAndKind(UUID serverId, ChannelKind kind);

    @Query("select coalesce(max(c.position), -1) from Channel c where c.serverId = :serverId")
    int maxPosition(UUID serverId);
}
