package com.connect.core.community.dto;

import com.connect.core.community.ChannelKind;
import com.connect.core.community.model.Channel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** A channel. Server channels have a server and a name; direct messages have neither (see DirectChannelView). */
public record ChannelView(
        UUID id,
        @Schema(types = {"string", "null"}, format = "uuid", description = "Null for direct messages")
        UUID serverId,
        @Schema(types = {"string", "null"}, description = "Null for 1:1 and unnamed group direct messages")
        String name,
        ChannelKind kind,
        int position) {

    public static ChannelView of(Channel channel) {
        return new ChannelView(channel.getId(), channel.getServerId(), channel.getName(), channel.getKind(),
                channel.getPosition());
    }
}
