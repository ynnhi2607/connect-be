package com.connect.core.community.dto;

import com.connect.core.community.model.Channel;
import com.connect.core.community.ChannelKind;
import java.util.UUID;

public record ChannelView(UUID id, UUID serverId, String name, ChannelKind kind, int position) {

    public static ChannelView of(Channel channel) {
        return new ChannelView(channel.getId(), channel.getServerId(), channel.getName(), channel.getKind(),
                channel.getPosition());
    }
}
