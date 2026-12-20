package com.connect.core.notification;

import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.notification.dto.NotificationPage;
import com.connect.core.notification.dto.NotificationView;
import com.connect.core.notification.repository.NotificationRepository;
import com.connect.core.notification.repository.NotificationRepository.NotificationRow;
import com.connect.core.shared.event.UserNotice;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The caller's notification inbox (mentions). */
@Service
public class NotificationService {

    public static final int MAX_PAGE = 50;
    private static final int EXCERPT = 140;
    private static final UserSummary UNKNOWN = new UserSummary(new UUID(0, 0), "deleted", "Deleted user");

    private final NotificationRepository repository;
    private final AccountService accounts;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, AccountService accounts,
            ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.accounts = accounts;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public NotificationPage page(UUID actorId, UUID before, int limit) {
        int size = Math.clamp(limit, 1, MAX_PAGE);
        List<NotificationRow> rows = repository.page(actorId, before, size + 1);
        boolean hasMore = rows.size() > size;
        List<NotificationRow> page = rows.stream().limit(size).toList();
        Map<UUID, UserSummary> actors = accounts.summaries(page.stream().map(NotificationRow::actorId).toList());
        List<NotificationView> views = page.stream()
                .map(row -> new NotificationView(row.id(), row.kind(), row.channelId(), row.serverId(),
                        row.messageId(), Long.toString(row.seq()), actors.getOrDefault(row.actorId(), UNKNOWN),
                        excerpt(row.body()), row.read(), row.createdAt()))
                .toList();
        String nextBefore = hasMore ? page.getLast().id().toString() : null;
        return new NotificationPage(views, hasMore, nextBefore, repository.unreadCount(actorId));
    }

    @Transactional
    public void markAllRead(UUID actorId) {
        repository.markAllRead(actorId, clock.instant());
        events.publishEvent(new UserNotice(Set.of(actorId), UserNotice.UNREAD));
    }

    private static String excerpt(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= EXCERPT ? body : body.substring(0, EXCERPT - 1) + "…";
    }
}
