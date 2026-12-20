package com.connect.core.community;

import com.connect.core.community.dto.InviteDtos.CreatedInvite;
import com.connect.core.community.dto.InviteDtos.InvitePreview;
import com.connect.core.community.dto.InviteDtos.InviteView;
import com.connect.core.community.dto.InviteDtos.JoinResult;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.Invite;
import com.connect.core.community.model.Server;
import com.connect.core.community.model.ServerMemberId;
import com.connect.core.community.repository.InviteRepository;
import com.connect.core.community.repository.ServerMemberRepository;
import com.connect.core.community.repository.ServerRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invite links. The token is 128 random bits, returned once and stored only as a SHA-256 hash, so a
 * database leak does not leak working invites.
 */
@Service
public class InviteService {

    public static final Duration MIN_TTL = Duration.ofHours(1);
    public static final Duration MAX_TTL = Duration.ofDays(30);
    public static final int MAX_USES_LIMIT = 1000;

    private static final int TOKEN_BYTES = 16;
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{16,64}");
    private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final InviteRepository invites;
    private final ServerRepository servers;
    private final ServerMemberRepository members;
    private final ServerAccess access;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public InviteService(InviteRepository invites, ServerRepository servers, ServerMemberRepository members,
            ServerAccess access, Clock clock) {
        this.invites = invites;
        this.servers = servers;
        this.members = members;
        this.access = access;
        this.clock = clock;
    }

    /** Any member may invite people. {@code maxUses == 0} means unlimited until expiry (as in Discord). */
    @Transactional
    public CreatedInvite create(UUID actorId, UUID serverId, Duration ttl, int maxUses) {
        if (ttl.compareTo(MIN_TTL) < 0 || ttl.compareTo(MAX_TTL) > 0 || maxUses < 0 || maxUses > MAX_USES_LIMIT) {
            throw new IllegalArgumentException("Invite limits must be validated by the caller");
        }
        access.requireMember(serverId, actorId);
        byte[] raw = new byte[TOKEN_BYTES];
        random.nextBytes(raw);
        String token = TOKEN_ENCODER.encodeToString(raw);
        Instant now = clock.instant();
        Integer storedMaxUses = maxUses == 0 ? null : maxUses;
        Invite invite = invites.save(new Invite(hash(token), serverId, actorId, now.plus(ttl), storedMaxUses, now));
        return new CreatedInvite(invite.getId(), token, invite.getExpiresAt(), maxUses);
    }

    @Transactional(readOnly = true)
    public List<InviteView> list(UUID actorId, UUID serverId) {
        access.requireModerator(serverId, actorId);
        return invites.findByServerIdOrderByCreatedAtDesc(serverId).stream().map(InviteView::of).toList();
    }

    @Transactional
    public void revoke(UUID actorId, UUID serverId, UUID inviteId) {
        access.requireModerator(serverId, actorId);
        Invite invite = invites.findById(inviteId)
                .filter(candidate -> candidate.getServerId().equals(serverId))
                .orElseThrow(CommunityException::inviteNotFound);
        invite.revoke(clock.instant());
    }

    @Transactional(readOnly = true)
    public InvitePreview preview(UUID actorId, String token) {
        Invite invite = usableInvite(token, clock.instant());
        Server server = servers.findById(invite.getServerId()).orElseThrow(CommunityException::inviteInvalid);
        return new InvitePreview(server.getId(), server.getName(), members.countByIdServerId(server.getId()),
                invite.getExpiresAt(), members.existsById(new ServerMemberId(server.getId(), actorId)));
    }

    /**
     * Joins through an invite. The membership insert comes first so that a member re-using a link is a
     * no-op that consumes nothing; a new membership is kept only if a use can still be consumed,
     * otherwise the whole transaction rolls back.
     */
    @Transactional
    public JoinResult join(UUID actorId, String token) {
        Instant now = clock.instant();
        Invite invite = usableInvite(token, now);
        if (members.insertMemberIfAbsent(invite.getServerId(), actorId, now) == 0) {
            return new JoinResult(invite.getServerId(), true);
        }
        if (invites.consumeUse(invite.getId(), now) == 0) {
            throw CommunityException.inviteInvalid();
        }
        return new JoinResult(invite.getServerId(), false);
    }

    private Invite usableInvite(String token, Instant now) {
        if (token == null || !TOKEN_FORMAT.matcher(token).matches()) {
            throw CommunityException.inviteInvalid();
        }
        return invites.findByTokenHash(hash(token))
                .filter(invite -> invite.isUsable(now))
                .orElseThrow(CommunityException::inviteInvalid);
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
