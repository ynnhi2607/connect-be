package com.connect.core.community;

import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Channel;
import com.connect.core.community.model.ServerMember;
import com.connect.core.community.model.ServerMemberId;
import com.connect.core.community.repository.ChannelRepository;
import com.connect.core.community.repository.ServerMemberRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Authorization checks shared by the community services. Every check is answered from the database
 * inside the caller's transaction, never from client input. Non-members get "not found" so the
 * existence of servers and channels does not leak.
 */
@Component
class ServerAccess {

    private final ServerMemberRepository members;
    private final ChannelRepository channels;

    ServerAccess(ServerMemberRepository members, ChannelRepository channels) {
        this.members = members;
        this.channels = channels;
    }

    ServerMember requireMember(UUID serverId, UUID userId) {
        return members.findById(new ServerMemberId(serverId, userId))
                .orElseThrow(CommunityException::serverNotFound);
    }

    ServerMember requireModerator(UUID serverId, UUID userId) {
        ServerMember member = requireMember(serverId, userId);
        if (!member.getRole().canModerate()) {
            throw CommunityException.insufficientRole();
        }
        return member;
    }

    ServerMember requireOwner(UUID serverId, UUID userId) {
        ServerMember member = requireMember(serverId, userId);
        if (member.getRole() != ServerRole.OWNER) {
            throw CommunityException.insufficientRole();
        }
        return member;
    }

    /** The channel, if it exists and the user belongs to its server. */
    Channel requireChannel(UUID channelId, UUID userId) {
        Channel channel = channels.findById(channelId).orElseThrow(CommunityException::channelNotFound);
        if (!members.existsById(new ServerMemberId(channel.getServerId(), userId))) {
            throw CommunityException.channelNotFound();
        }
        return channel;
    }
}
