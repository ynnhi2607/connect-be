package com.connect.core.messaging.repository;

import com.connect.core.messaging.dto.CallSummary;
import com.connect.core.messaging.model.MessageRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain JDBC on the write path: the SQL is the contract, nothing is generated behind our back. */
@Repository
public class MessageRepository {

    private static final String COLUMNS =
            "id, channel_id, author_id, created_seq, body, version, created_at, edited_at, deleted_at, "
            + "kind, call_outcome, call_video, call_duration_seconds";

    private final JdbcClient jdbc;

    public MessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(MessageRow message) {
        jdbc.sql("""
                        insert into messages (id, channel_id, author_id, created_seq, body, version, created_at,
                                              kind, call_outcome, call_video, call_duration_seconds)
                        values (:id, :channelId, :authorId, :seq, :body, :version, :createdAt,
                                :kind, :callOutcome, :callVideo, :callDuration)""")
                .param("id", message.id())
                .param("channelId", message.channelId())
                .param("authorId", message.authorId())
                .param("seq", message.seq())
                .param("body", message.body())
                .param("version", message.version())
                .param("createdAt", Timestamp.from(message.createdAt()))
                .param("kind", message.isCall() ? "CALL" : "TEXT")
                .param("callOutcome", message.isCall() ? message.call().outcome() : null)
                .param("callVideo", message.isCall() ? message.call().video() : null)
                .param("callDuration", message.isCall() ? message.call().durationSeconds() : null)
                .update();
    }

    /** Keyset page: messages with {@code created_seq < before}, newest first. Never OFFSET. */
    public List<MessageRow> findBefore(UUID channelId, long before, int limit) {
        return jdbc.sql("select " + COLUMNS + """
                         from messages
                        where channel_id = :channelId and created_seq < :before
                        order by created_seq desc
                        limit :limit""")
                .param("channelId", channelId)
                .param("before", before)
                .param("limit", limit)
                .query(MessageRepository::map)
                .list();
    }

    /**
     * Loads and row-locks a message of the channel. Called after the channel lock, keeping the lock order
     * membership, channel, message.
     */
    public Optional<MessageRow> findForUpdate(UUID channelId, UUID messageId) {
        return jdbc.sql("select " + COLUMNS + " from messages where id = :id and channel_id = :channelId for update")
                .param("id", messageId)
                .param("channelId", channelId)
                .query(MessageRepository::map)
                .optional();
    }

    /** @return the new version */
    public int updateBody(UUID messageId, String body, Instant editedAt) {
        return jdbc.sql("""
                        update messages set body = :body, version = version + 1, edited_at = :editedAt
                        where id = :id returning version""")
                .param("id", messageId)
                .param("body", body)
                .param("editedAt", Timestamp.from(editedAt))
                .query(Integer.class)
                .single();
    }

    /** Erases the content and marks the message deleted. @return the new version */
    public int tombstone(UUID messageId, Instant deletedAt) {
        return jdbc.sql("""
                        update messages set body = '', version = version + 1, deleted_at = :deletedAt
                        where id = :id returning version""")
                .param("id", messageId)
                .param("deletedAt", Timestamp.from(deletedAt))
                .query(Integer.class)
                .single();
    }

    private static MessageRow map(ResultSet rs, int row) throws SQLException {
        return new MessageRow(
                rs.getObject("id", UUID.class),
                rs.getObject("channel_id", UUID.class),
                rs.getObject("author_id", UUID.class),
                rs.getLong("created_seq"),
                rs.getString("body"),
                rs.getInt("version"),
                rs.getTimestamp("created_at").toInstant(),
                instant(rs.getTimestamp("edited_at")),
                instant(rs.getTimestamp("deleted_at")),
                "CALL".equals(rs.getString("kind"))
                        ? new CallSummary(rs.getString("call_outcome"), rs.getBoolean("call_video"),
                                rs.getObject("call_duration_seconds", Integer.class))
                        : null);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
