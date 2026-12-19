package com.connect.core.community;

import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.community.dto.DirectChannelView;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Channel;
import com.connect.core.community.repository.ChannelRepository;
import com.connect.core.community.repository.ParticipantRepository;
import com.connect.core.community.repository.ParticipantRepository.DirectRow;
import com.connect.core.community.repository.ServerMemberRepository;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import com.connect.core.shared.event.UserNotice;
import com.connect.core.shared.lock.PairLocks;
import com.connect.core.social.RelationshipService;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Direct messages: 1:1 conversations and small groups. They are channels without a server, so sending,
 * history, edits, reactions, realtime delivery and catch-up all work exactly as in server channels.
 *
 * <ul>
 *   <li>1:1: at most one per pair ({@code direct_pairs}, created under the pair's advisory lock). Allowed
 *       between friends or people sharing a server, and never across a block. A later block makes an
 *       existing conversation read-only (enforced when writing, see {@link ChannelSequencer}).
 *   <li>Groups: 3 to {@value #MAX_GROUP_SIZE} people. Anyone in the group may add their friends; the owner
 *       may remove people; anyone may leave (ownership passes to the longest-standing member; the last one
 *       out deletes the conversation). Membership changes lock the channel row so the size limit holds.
 *       A removed participant's live subscriptions are closed on every node.
 * </ul>
 */
@Service
public class DirectMessageService {

    public static final int MAX_GROUP_SIZE = 10;
    public static final int MIN_GROUP_SIZE = 3;
    private static final String PAIR = "direct-message";

    private final ChannelRepository channels;
    private final ParticipantRepository participants;
    private final ServerMemberRepository members;
    private final RelationshipService relationships;
    private final AccountService accounts;
    private final PairLocks locks;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public DirectMessageService(ChannelRepository channels, ParticipantRepository participants,
            ServerMemberRepository members, RelationshipService relationships, AccountService accounts,
            PairLocks locks, ApplicationEventPublisher events, Clock clock) {
        this.channels = channels;
        this.participants = participants;
        this.members = members;
        this.relationships = relationships;
        this.accounts = accounts;
        this.locks = locks;
        this.events = events;
        this.clock = clock;
    }

    /** The result of opening a 1:1 conversation: {@code created} is false when it already existed. */
    public record Opened(DirectChannelView channel, boolean created) {
    }

    /** Opens (or returns) the 1:1 conversation with {@code otherId}. */
    @Transactional
    public Opened open(UUID actorId, UUID otherId) {
        if (actorId.equals(otherId)) {
            throw CommunityException.cannotTargetSelf();
        }
        if (accounts.summaries(List.of(otherId)).isEmpty()) {
            throw CommunityException.userNotFound();
        }
        locks.lock(PAIR, actorId, otherId);
        UUID low = PairLocks.low(actorId, otherId);
        UUID high = PairLocks.high(actorId, otherId);
        var existing = participants.directChannel(low, high);
        if (existing.isPresent()) {
            return new Opened(view(actorId, existing.get()), false);
        }
        if (relationships.blockedEitherWay(actorId, otherId)
                || !(relationships.areFriends(actorId, otherId) || members.shareAServer(actorId, otherId))) {
            throw CommunityException.directMessageNotAllowed();
        }
        Instant now = clock.instant();
        Channel channel = channels.saveAndFlush(Channel.direct(ChannelKind.DM, null, null, now));
        participants.insert(channel.getId(), actorId, now);
        participants.insert(channel.getId(), otherId, now);
        participants.insertDirectPair(low, high, channel.getId());
        notice(Set.of(actorId, otherId));
        return new Opened(view(actorId, channel.getId()), true);
    }

    /** Creates a group with the caller's friends. */
    @Transactional
    public DirectChannelView createGroup(UUID actorId, Collection<UUID> userIds, String rawName) {
        Set<UUID> others = new LinkedHashSet<>(userIds);
        others.remove(actorId);
        if (others.size() + 1 < MIN_GROUP_SIZE || others.size() + 1 > MAX_GROUP_SIZE) {
            throw CommunityException.groupSize(MIN_GROUP_SIZE, MAX_GROUP_SIZE);
        }
        requireFriends(actorId, others);
        Instant now = clock.instant();
        Channel channel = channels.saveAndFlush(Channel.direct(ChannelKind.GROUP_DM, normalizeName(rawName), actorId,
                now));
        participants.insert(channel.getId(), actorId, now);
        others.forEach(other -> participants.insert(channel.getId(), other, now));
        Set<UUID> everyone = new HashSet<>(others);
        everyone.add(actorId);
        notice(everyone);
        return view(actorId, channel.getId());
    }

    /** The caller's conversations, most recently active first. */
    @Transactional(readOnly = true)
    public List<DirectChannelView> list(UUID actorId) {
        List<DirectRow> rows = participants.directChannelsOf(actorId);
        return views(rows);
    }

    @Transactional(readOnly = true)
    public DirectChannelView get(UUID actorId, UUID channelId) {
        return view(actorId, channelId);
    }

    @Transactional
    public DirectChannelView rename(UUID actorId, UUID channelId, String rawName) {
        Channel channel = requireGroup(actorId, channelId);
        channel.rename(normalizeName(rawName));
        channels.saveAndFlush(channel);
        notice(Set.copyOf(participants.participants(channelId)));
        return view(actorId, channelId);
    }

    /** Adds one of the caller's friends to a group the caller is in. Idempotent. */
    @Transactional
    public DirectChannelView addParticipant(UUID actorId, UUID channelId, UUID userId) {
        requireGroup(actorId, channelId);
        requireFriends(actorId, Set.of(userId));
        participants.lockChannel(channelId);
        List<UUID> current = participants.participants(channelId);
        if (!current.contains(userId)) {
            if (current.size() >= MAX_GROUP_SIZE) {
                throw CommunityException.groupFull(MAX_GROUP_SIZE);
            }
            participants.insert(channelId, userId, clock.instant());
            Set<UUID> everyone = new HashSet<>(current);
            everyone.add(userId);
            notice(everyone);
        }
        return view(actorId, channelId);
    }

    /**
     * Removes someone from a group: yourself (leave) or, as the owner, anyone else. The participant row
     * is deleted before the channel row is locked, the same order writers use, so this waits for an
     * in-flight message of the removed person and they cannot write afterwards.
     */
    @Transactional
    public void removeParticipant(UUID actorId, UUID channelId, UUID userId) {
        Channel channel = requireGroup(actorId, channelId);
        if (!actorId.equals(userId) && !actorId.equals(channel.getOwnerId())) {
            throw CommunityException.notGroupOwner();
        }
        if (!participants.delete(channelId, userId)) {
            return;
        }
        participants.lockChannel(channelId);
        List<UUID> remaining = participants.participants(channelId);
        if (remaining.isEmpty()) {
            channels.deleteById(channelId);
        } else if (userId.equals(channel.getOwnerId())) {
            channel.transferOwnership(remaining.getFirst());
            channels.saveAndFlush(channel);
        }
        events.publishEvent(new AccessRevoked.ParticipantRemoved(channelId, userId));
        Set<UUID> everyone = new HashSet<>(remaining);
        everyone.add(userId);
        notice(everyone);
    }

    /**
     * The other person of a 1:1 conversation the caller may call: they must be a participant, and a
     * block in either direction forbids calling (like writing). Groups cannot be called (phase 5b adds
     * voice channels for many people).
     */
    @Transactional(readOnly = true)
    public UserSummary callPeer(UUID actorId, UUID channelId) {
        Channel channel = channels.findById(channelId).orElseThrow(CommunityException::channelNotFound);
        if (!channel.getKind().isDirect() || !participants.isParticipant(channelId, actorId)) {
            throw CommunityException.channelNotFound();
        }
        if (channel.getKind() != ChannelKind.DM) {
            throw CommunityException.notADirectConversation();
        }
        UUID peerId = participants.participants(channelId).stream()
                .filter(id -> !id.equals(actorId))
                .findFirst()
                .orElseThrow(CommunityException::channelNotFound);
        if (relationships.blockedEitherWay(actorId, peerId)) {
            throw CommunityException.directMessageBlocked();
        }
        UserSummary peer = accounts.summaries(List.of(peerId)).get(peerId);
        if (peer == null) {
            throw CommunityException.userNotFound();
        }
        return peer;
    }

    /** Participants of a direct message channel; empty for server channels or unknown ids. */
    @Transactional(readOnly = true)
    public List<UUID> participantsOf(UUID channelId) {
        return participants.participants(channelId);
    }

    private Channel requireGroup(UUID actorId, UUID channelId) {
        Channel channel = channels.findById(channelId).orElseThrow(CommunityException::channelNotFound);
        if (!channel.getKind().isDirect() || !participants.isParticipant(channelId, actorId)) {
            throw CommunityException.channelNotFound();
        }
        if (channel.getKind() != ChannelKind.GROUP_DM) {
            throw CommunityException.notAGroup();
        }
        return channel;
    }

    private void requireFriends(UUID actorId, Collection<UUID> others) {
        Map<UUID, UserSummary> known = accounts.summaries(others);
        for (UUID other : others) {
            if (!known.containsKey(other)) {
                throw CommunityException.userNotFound();
            }
            if (!relationships.areFriends(actorId, other)) {
                throw CommunityException.notFriends();
            }
        }
    }

    private DirectChannelView view(UUID actorId, UUID channelId) {
        return participants.directChannelsOf(actorId).stream()
                .filter(row -> row.channelId().equals(channelId))
                .findFirst()
                .map(row -> views(List.of(row)).getFirst())
                .orElseThrow(CommunityException::channelNotFound);
    }

    private List<DirectChannelView> views(List<DirectRow> rows) {
        Map<UUID, List<UUID>> byChannel = participants.participants(rows.stream().map(DirectRow::channelId).toList());
        Set<UUID> userIds = new HashSet<>();
        byChannel.values().forEach(userIds::addAll);
        Map<UUID, UserSummary> users = accounts.summaries(userIds);
        return rows.stream()
                .map(row -> new DirectChannelView(row.channelId(), ChannelKind.valueOf(row.kind()), row.name(),
                        row.ownerId(),
                        byChannel.getOrDefault(row.channelId(), List.of()).stream()
                                .map(users::get)
                                .filter(Objects::nonNull)
                                .toList(),
                        row.lastMessageAt(), row.createdAt()))
                .toList();
    }

    private static String normalizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String name = raw.strip();
        return name.length() > Channel.NAME_MAX ? name.substring(0, Channel.NAME_MAX) : name;
    }

    private void notice(Set<UUID> userIds) {
        events.publishEvent(new UserNotice(userIds, UserNotice.DIRECT_MESSAGES));
    }
}
