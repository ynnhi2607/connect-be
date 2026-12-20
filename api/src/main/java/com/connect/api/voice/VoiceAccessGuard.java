package com.connect.api.voice;

import com.connect.core.community.CommunityDirectory;
import com.connect.core.community.dto.AccessRevoked;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps voice rooms in line with server membership. LiveKit only checks the token when someone joins,
 * so losing access must be enforced from here:
 *
 * <ul>
 *   <li>right after a revocation commits: removed members are removed from the server's rooms, deleted
 *       channels' and servers' rooms are closed;
 *   <li>periodically: everyone in a voice room is checked against the database and removed if they are
 *       no longer a member (covers a failed call above, or a rejoin with a still-valid token).
 * </ul>
 *
 * Both are idempotent, so every node may run them.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VoiceProperties.class)
class VoiceAccessGuard {

    private static final Logger log = LoggerFactory.getLogger(VoiceAccessGuard.class);

    private final VoiceProperties properties;
    private final LiveKitRooms rooms;
    private final CommunityDirectory directory;

    VoiceAccessGuard(VoiceProperties properties, LiveKitRooms rooms, CommunityDirectory directory) {
        this.properties = properties;
        this.rooms = rooms;
        this.directory = directory;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(AccessRevoked revoked) {
        if (!properties.enabled()) {
            return;
        }
        // Off the request thread: a slow SFU must not delay the response that revoked access.
        Thread.ofVirtual().name("voice-revocation").start(() -> {
            try {
                switch (revoked) {
                    case AccessRevoked.MemberRemoved removed ->
                            rooms.rooms(VoiceService.serverPrefix(removed.serverId())).forEach(room ->
                                    rooms.removeParticipant(room.name(), removed.userId().toString()));
                    case AccessRevoked.ServerDeleted deleted ->
                            rooms.rooms(VoiceService.serverPrefix(deleted.serverId()))
                                    .forEach(room -> rooms.deleteRoom(room.name()));
                    case AccessRevoked.ChannelDeleted deleted ->
                            rooms.deleteRoom(VoiceService.room(deleted.serverId(), deleted.channelId()));
                    case AccessRevoked.ParticipantRemoved ignored -> {
                        // direct messages have no voice rooms
                    }
                }
            } catch (RuntimeException failure) {
                log.warn("Voice revocation for {} failed; the audit will retry: {}", revoked, failure.getMessage());
            }
        });
    }

    @Scheduled(fixedDelayString = "${app.voice.audit-interval:30s}")
    void audit() {
        if (!properties.enabled()) {
            return;
        }
        try {
            for (LiveKitRooms.Room room : rooms.rooms(VoiceService.ROOM_PREFIX)) {
                if (room.participants() == 0) {
                    continue;
                }
                UUID channelId = channelOf(room.name());
                if (channelId == null) {
                    continue;
                }
                List<CommunityDirectory.Access> present = new ArrayList<>();
                rooms.participants(room.name()).forEach(p -> {
                    UUID userId = VoiceService.parse(p.identity());
                    if (userId != null) {
                        present.add(new CommunityDirectory.Access(userId, channelId));
                    }
                });
                Set<CommunityDirectory.Access> allowed = directory.stillReadable(present);
                present.stream().filter(access -> !allowed.contains(access)).forEach(stale -> {
                    log.info("Removing {} from voice room {}: no longer a member", stale.userId(), room.name());
                    rooms.removeParticipant(room.name(), stale.userId().toString());
                });
            }
        } catch (RuntimeException failure) {
            log.warn("Voice audit skipped: {}", failure.getMessage());
        }
    }

    /** {@code voice:<serverId>:<channelId>} to the channel id. */
    static UUID channelOf(String room) {
        int last = room.lastIndexOf(':');
        return last < 0 ? null : VoiceService.parse(room.substring(last + 1));
    }
}
