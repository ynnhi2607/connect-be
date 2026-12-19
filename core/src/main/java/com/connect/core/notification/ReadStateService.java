package com.connect.core.notification;

import com.connect.core.community.ChannelSequencer;
import com.connect.core.community.ChannelService;
import com.connect.core.notification.dto.ReadStateView;
import com.connect.core.notification.dto.UnreadView;
import com.connect.core.notification.repository.NotificationRepository;
import com.connect.core.shared.event.UserNotice;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read positions. The position is monotonic (a late or duplicated request cannot move it back) and
 * capped by the channel head (a client cannot mark the future as read). Unread counts are computed
 * from the message log on demand, so replays and duplicates can never inflate them.
 */
@Service
public class ReadStateService {

    private final NotificationRepository repository;
    private final ChannelService channels;
    private final ChannelSequencer sequencer;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ReadStateService(NotificationRepository repository, ChannelService channels, ChannelSequencer sequencer,
            ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.channels = channels;
        this.sequencer = sequencer;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public ReadStateView markRead(UUID actorId, UUID channelId, long seq) {
        channels.get(actorId, channelId);
        long capped = Math.max(0, Math.min(seq, sequencer.head(channelId)));
        Instant now = clock.instant();
        long position = repository.advance(actorId, channelId, capped, now);
        repository.markMentionsRead(actorId, channelId, position, now);
        // The user's other tabs and devices update their badges.
        events.publishEvent(new UserNotice(Set.of(actorId), UserNotice.UNREAD));
        return new ReadStateView(channelId, Long.toString(position));
    }

    @Transactional(readOnly = true)
    public List<UnreadView> unread(UUID actorId) {
        return repository.unread(actorId);
    }
}
