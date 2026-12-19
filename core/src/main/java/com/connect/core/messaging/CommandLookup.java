package com.connect.core.messaging;

import com.connect.core.messaging.repository.CommandRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a command id already committed. Lets the rate limiter skip charging retries: a client that
 * repeats a timed-out request with the same Idempotency-Key gets the stored result, not a 429.
 */
@Service
public class CommandLookup {

    private final CommandRepository commands;

    public CommandLookup(CommandRepository commands) {
        this.commands = commands;
    }

    @Transactional(readOnly = true)
    public boolean isCommitted(UUID actorId, UUID channelId, UUID commandId) {
        return commands.find(channelId, actorId, commandId).isPresent();
    }
}
