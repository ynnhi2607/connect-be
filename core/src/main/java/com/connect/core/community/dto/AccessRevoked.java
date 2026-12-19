package com.connect.core.community.dto;

import java.util.UUID;

/**
 * Application events published inside the transaction that removes access. Listeners must react after
 * commit (e.g. close live subscriptions). Events already delivered before the revocation committed
 * cannot be taken back; that bounded race is accepted and documented.
 */
public sealed interface AccessRevoked {

    /** The user left or was removed from the server. */
    record MemberRemoved(UUID serverId, UUID userId) implements AccessRevoked {
    }

    record ServerDeleted(UUID serverId) implements AccessRevoked {
    }

    record ChannelDeleted(UUID serverId, UUID channelId) implements AccessRevoked {
    }

    /** The user left or was removed from a group direct message. */
    record ParticipantRemoved(UUID channelId, UUID userId) implements AccessRevoked {
    }
}
