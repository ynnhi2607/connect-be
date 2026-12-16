package com.connect.core.community.dto;

import com.connect.core.community.model.Invite;
import java.time.Instant;
import java.util.UUID;

public final class InviteDtos {

    private InviteDtos() {
    }

    /** Returned once at creation; the token is never retrievable again. {@code maxUses == 0}: unlimited. */
    public record CreatedInvite(UUID id, String token, Instant expiresAt, int maxUses) {
    }

    /** Invite metadata for moderators; never contains the token. {@code maxUses == 0}: unlimited. */
    public record InviteView(UUID id, UUID createdBy, Instant createdAt, Instant expiresAt, int maxUses,
            int usedCount, boolean revoked) {

        public static InviteView of(Invite invite) {
            return new InviteView(invite.getId(), invite.getCreatedBy(), invite.getCreatedAt(), invite.getExpiresAt(),
                    invite.getMaxUses() == null ? 0 : invite.getMaxUses(), invite.getUsedCount(), invite.getRevokedAt() != null);
        }
    }

    /** What someone holding the link sees before joining. */
    public record InvitePreview(UUID serverId, String serverName, long memberCount, Instant expiresAt,
            boolean alreadyMember) {
    }

    public record JoinResult(UUID serverId, boolean alreadyMember) {
    }
}
