package com.connect.core.messaging.repository;

import com.connect.core.messaging.model.StoredCommand;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Idempotency records scoped to (channel, actor, command id). */
@Repository
public class CommandRepository {

    private final JdbcClient jdbc;

    public CommandRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StoredCommand> find(UUID channelId, UUID actorId, UUID commandId) {
        return jdbc.sql("""
                        select request_hash, result::text as result
                        from commands
                        where channel_id = :channelId and actor_id = :actorId and command_id = :commandId""")
                .param("channelId", channelId)
                .param("actorId", actorId)
                .param("commandId", commandId)
                .query((rs, row) -> new StoredCommand(rs.getBytes("request_hash"), rs.getString("result")))
                .optional();
    }

    public void insert(UUID channelId, UUID actorId, UUID commandId, byte[] requestHash, String resultJson,
            Instant createdAt) {
        jdbc.sql("""
                        insert into commands (channel_id, actor_id, command_id, request_hash, result, created_at)
                        values (:channelId, :actorId, :commandId, :requestHash, cast(:result as jsonb), :createdAt)""")
                .param("channelId", channelId)
                .param("actorId", actorId)
                .param("commandId", commandId)
                .param("requestHash", requestHash)
                .param("result", resultJson)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }
}
