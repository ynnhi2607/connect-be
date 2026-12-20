package com.connect.core.community;

import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.community.dto.ChannelView;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Channel;
import com.connect.core.community.repository.ChannelRepository;
import com.connect.core.community.repository.ServerRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {

    private final ChannelRepository channels;
    private final ServerRepository servers;
    private final ServerAccess access;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ChannelService(ChannelRepository channels, ServerRepository servers, ServerAccess access,
            ApplicationEventPublisher events, Clock clock) {
        this.channels = channels;
        this.servers = servers;
        this.access = access;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ChannelView> list(UUID actorId, UUID serverId) {
        access.requireMember(serverId, actorId);
        return channels.findByServerIdOrderByPositionAscIdAsc(serverId).stream().map(ChannelView::of).toList();
    }

    /** The channel if the caller may read it. Other modules use this as their access check. */
    @Transactional(readOnly = true)
    public ChannelView get(UUID actorId, UUID channelId) {
        return ChannelView.of(access.requireChannel(channelId, actorId));
    }

    @Transactional
    public ChannelView create(UUID actorId, UUID serverId, String rawName) {
        return create(actorId, serverId, rawName, ChannelKind.TEXT);
    }

    /** Creates a text or voice channel (owner or moderator). */
    @Transactional
    public ChannelView create(UUID actorId, UUID serverId, String rawName, ChannelKind kind) {
        if (kind.isDirect()) {
            throw CommunityException.invalidChannelKind();
        }
        access.requireModerator(serverId, actorId);
        String name = Channel.normalizeName(rawName).orElseThrow(CommunityException::invalidChannelName);
        if (channels.existsByServerIdAndName(serverId, name)) {
            throw CommunityException.channelNameTaken();
        }
        Channel channel = new Channel(serverId, name, kind, channels.maxPosition(serverId) + 1, clock.instant());
        return ChannelView.of(saveUnique(channel));
    }

    @Transactional
    public ChannelView rename(UUID actorId, UUID channelId, String rawName) {
        Channel channel = access.requireServerChannel(channelId, actorId);
        access.requireModerator(channel.getServerId(), actorId);
        String name = Channel.normalizeName(rawName).orElseThrow(CommunityException::invalidChannelName);
        if (!name.equals(channel.getName())) {
            if (channels.existsByServerIdAndName(channel.getServerId(), name)) {
                throw CommunityException.channelNameTaken();
            }
            channel.rename(name);
            saveUnique(channel);
        }
        return ChannelView.of(channel);
    }

    /**
     * Deletes a channel, keeping at least one text channel per server. The server row is locked first so
     * two concurrent deletions cannot both pass the "more than one text channel" check.
     */
    @Transactional
    public void delete(UUID actorId, UUID channelId) {
        Channel channel = access.requireServerChannel(channelId, actorId);
        access.requireModerator(channel.getServerId(), actorId);
        servers.lockById(channel.getServerId());
        if (channel.getKind() == ChannelKind.TEXT
                && channels.countByServerIdAndKind(channel.getServerId(), ChannelKind.TEXT) <= 1) {
            throw CommunityException.lastChannel();
        }
        channels.delete(channel);
        events.publishEvent(new AccessRevoked.ChannelDeleted(channel.getServerId(), channelId));
    }

    /** Two concurrent creations with the same name: the unique constraint decides, the loser gets 409. */
    private Channel saveUnique(Channel channel) {
        try {
            return channels.saveAndFlush(channel);
        } catch (DataIntegrityViolationException raceLost) {
            throw CommunityException.channelNameTaken();
        }
    }
}
