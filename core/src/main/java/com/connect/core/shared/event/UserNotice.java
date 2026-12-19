package com.connect.core.shared.event;

import java.util.Set;
import java.util.UUID;

/**
 * "Something you can see changed, refetch it": published inside a transaction, relayed after commit to
 * the users' open sockets as an ephemeral hint. Carries no state, so a lost or duplicated notice is
 * harmless; clients also refetch on reconnect.
 *
 * @param topic what to refetch: {@link #RELATIONSHIPS} or {@link #DIRECT_MESSAGES}
 */
public record UserNotice(Set<UUID> userIds, String topic) {

    public static final String RELATIONSHIPS = "relationships";
    public static final String DIRECT_MESSAGES = "dms";

    public UserNotice {
        userIds = Set.copyOf(userIds);
    }
}
