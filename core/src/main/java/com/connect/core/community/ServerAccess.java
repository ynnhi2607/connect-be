package com.connect.core.community;

import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Channel;
import com.connect.core.community.model.ServerMember;
import com.connect.core.community.model.ServerMemberId;
import com.connect.core.community.repository.ChannelRepository;
import com.connect.core.community.repository.ParticipantRepository;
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
    private final ParticipantRepository participants;

    ServerAccess(ServerMemberRepository members, ChannelRepository channels, ParticipantRepository participants) {
        this.members = members;
        this.channels = channels;
        this.participants = participants;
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

    /**
     * The channel, if it exists and the user may read it: a member of its server, or a participant of a
     * direct message.
     */
    Channel requireChannel(UUID channelId, UUID userId) {
        Channel channel = channels.findById(channelId).orElseThrow(CommunityException::channelNotFound);
        boolean allowed = channel.getServerId() == null
                ? participants.isParticipant(channelId, userId)
                : members.existsById(new ServerMemberId(channel.getServerId(), userId));
        if (!allowed) {
            throw CommunityException.channelNotFound();
        }
        return channel;
    }

    /** A server channel the user can read; direct messages are "not found" here. */
    Channel requireServerChannel(UUID channelId, UUID userId) {
        Channel channel = requireChannel(channelId, userId);
        if (channel.getServerId() == null) {
            throw CommunityException.channelNotFound();
        }
        return channel;
    }
}
