package com.connect.core.community;

import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.community.dto.ChannelView;
import com.connect.core.community.dto.ServerDetail;
import com.connect.core.community.dto.ServerSummary;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Channel;
import com.connect.core.community.model.Server;
import com.connect.core.community.model.ServerMember;
import com.connect.core.community.repository.ChannelRepository;
import com.connect.core.community.repository.ServerMemberRepository;
import com.connect.core.community.repository.ServerRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServerService {

    static final String DEFAULT_CHANNEL = "general";

    private final ServerRepository servers;
    private final ServerMemberRepository members;
    private final ChannelRepository channels;
    private final ServerAccess access;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ServerService(ServerRepository servers, ServerMemberRepository members, ChannelRepository channels,
            ServerAccess access, ApplicationEventPublisher events, Clock clock) {
        this.servers = servers;
        this.members = members;
        this.channels = channels;
        this.access = access;
        this.events = events;
        this.clock = clock;
    }

    /** Creates a server with the caller as its owner and a #general channel, in one transaction. */
    @Transactional
    public ServerDetail create(UUID actorId, String name) {
        Instant now = clock.instant();
        Server server = servers.saveAndFlush(new Server(name, actorId, now));
        members.save(new ServerMember(server.getId(), actorId, ServerRole.OWNER, now));
        channels.save(new Channel(server.getId(), DEFAULT_CHANNEL, ChannelKind.TEXT, 0, now));
        return detail(server, ServerRole.OWNER);
    }

    @Transactional(readOnly = true)
    public List<ServerSummary> listMine(UUID actorId) {
        return servers.findSummariesForMember(actorId);
    }

    @Transactional(readOnly = true)
    public ServerDetail get(UUID actorId, UUID serverId) {
        ServerMember member = access.requireMember(serverId, actorId);
        return detail(servers.findById(serverId).orElseThrow(CommunityException::serverNotFound), member.getRole());
    }

    @Transactional
    public ServerDetail rename(UUID actorId, UUID serverId, String name) {
        access.requireOwner(serverId, actorId);
        Server server = servers.findById(serverId).orElseThrow(CommunityException::serverNotFound);
        server.rename(name);
        return detail(server, ServerRole.OWNER);
    }

    /** Deletes the server; channels, memberships and invites cascade in the database. */
    @Transactional
    public void delete(UUID actorId, UUID serverId) {
        access.requireOwner(serverId, actorId);
        servers.deleteById(serverId);
        events.publishEvent(new AccessRevoked.ServerDeleted(serverId));
    }

    @Transactional
    public void leave(UUID actorId, UUID serverId) {
        ServerMember member = access.requireMember(serverId, actorId);
        if (member.getRole() == ServerRole.OWNER) {
            throw CommunityException.ownerCannotLeave();
        }
        members.delete(member);
        events.publishEvent(new AccessRevoked.MemberRemoved(serverId, actorId));
    }

    private ServerDetail detail(Server server, ServerRole myRole) {
        List<ChannelView> channelViews = channels.findByServerIdOrderByPositionAscIdAsc(server.getId()).stream()
                .map(ChannelView::of)
                .toList();
        return new ServerDetail(server.getId(), server.getName(), server.getOwnerId(), myRole,
                members.countByIdServerId(server.getId()), channelViews, server.getCreatedAt());
    }
}
