package com.connect.api.voice;

import com.connect.core.community.ChannelKind;
import com.connect.core.community.ChannelService;
import com.connect.core.community.dto.ChannelView;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Voice channels: membership is checked here, media runs through LiveKit. Rooms are named
 * {@code voice:<serverId>:<channelId>} so a server's rooms can be found (and closed) by prefix.
 */
@Service
public class VoiceService {

    private static final Logger log = LoggerFactory.getLogger(VoiceService.class);
    static final String ROOM_PREFIX = "voice:";

    /** Everything a client needs to join: connect to {@code url} with {@code token}. */
    public record VoiceJoin(String url, String token, String room, Instant expiresAt) {
    }

    public record VoiceParticipant(UUID userId, String displayName) {
    }

    /** Who is in each voice channel of a server right now (channels with nobody are left out). */
    public record VoiceState(UUID channelId, List<VoiceParticipant> participants) {
    }

    private final VoiceProperties properties;
    private final ChannelService channels;
    private final AccountService accounts;
    private final LiveKitTokens tokens;
    private final LiveKitRooms rooms;

    VoiceService(VoiceProperties properties, ChannelService channels, AccountService accounts, LiveKitTokens tokens,
            LiveKitRooms rooms) {
        this.properties = properties;
        this.channels = channels;
        this.accounts = accounts;
        this.tokens = tokens;
        this.rooms = rooms;
    }

    static String room(UUID serverId, UUID channelId) {
        return ROOM_PREFIX + serverId + ":" + channelId;
    }

    static String serverPrefix(UUID serverId) {
        return ROOM_PREFIX + serverId + ":";
    }

    /** A short-lived token for one voice channel of a server the caller belongs to. */
    public VoiceJoin join(UUID actorId, UUID channelId) {
        ChannelView channel = channels.get(actorId, channelId);
        if (channel.kind() != ChannelKind.VOICE) {
            throw CommunityException.notAVoiceChannel();
        }
        if (!properties.enabled()) {
            throw VoiceUnavailableException.notConfigured();
        }
        UserSummary me = accounts.summaries(List.of(actorId)).get(actorId);
        String room = room(channel.serverId(), channelId);
        return new VoiceJoin(properties.url(), tokens.join(room, actorId, me == null ? "" : me.displayName()), room,
                tokens.expiryOfJoin());
    }

    /** Live participants per voice channel; empty when voice is disabled or LiveKit is unreachable. */
    public List<VoiceState> states(UUID actorId, UUID serverId) {
        List<ChannelView> voiceChannels = channels.list(actorId, serverId).stream()
                .filter(channel -> channel.kind() == ChannelKind.VOICE)
                .toList();
        if (voiceChannels.isEmpty() || !properties.enabled()) {
            return List.of();
        }
        try {
            Map<String, Integer> occupied = new HashMap<>();
            rooms.rooms(serverPrefix(serverId)).forEach(room -> occupied.put(room.name(), room.participants()));
            List<VoiceState> states = new ArrayList<>();
            for (ChannelView channel : voiceChannels) {
                String room = room(serverId, channel.id());
                if (occupied.getOrDefault(room, 0) == 0) {
                    continue;
                }
                List<VoiceParticipant> people = rooms.participants(room).stream()
                        .map(p -> new VoiceParticipant(parse(p.identity()), p.name()))
                        .filter(p -> p.userId() != null)
                        .toList();
                if (!people.isEmpty()) {
                    states.add(new VoiceState(channel.id(), people));
                }
            }
            return states;
        } catch (RuntimeException unreachable) {
            log.warn("Voice states unavailable: {}", unreachable.getMessage());
            return List.of();
        }
    }

    static UUID parse(String identity) {
        try {
            return UUID.fromString(identity);
        } catch (IllegalArgumentException notAUser) {
            return null;
        }
    }

    /** Voice is not configured on this deployment (503). */
    public static final class VoiceUnavailableException extends RuntimeException {

        private VoiceUnavailableException(String message) {
            super(message, null, false, false);
        }

        static VoiceUnavailableException notConfigured() {
            return new VoiceUnavailableException("Voice channels are not available on this server.");
        }
    }

}
