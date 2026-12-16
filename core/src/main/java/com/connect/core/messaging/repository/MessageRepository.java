package com.connect.core.messaging.repository;

import com.connect.core.messaging.model.MessageRow;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain JDBC on the write path: the SQL is the contract, nothing is generated behind our back. */
@Repository
public class MessageRepository {

    private final JdbcClient jdbc;

    public MessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(MessageRow message) {
        jdbc.sql("""
                        insert into messages (id, channel_id, author_id, created_seq, body, version, created_at)
                        values (:id, :channelId, :authorId, :seq, :body, :version, :createdAt)""")
                .param("id", message.id())
                .param("channelId", message.channelId())
                .param("authorId", message.authorId())
                .param("seq", message.seq())
                .param("body", message.body())
                .param("version", message.version())
                .param("createdAt", Timestamp.from(message.createdAt()))
                .update();
    }

    /** Keyset page: messages with {@code created_seq < before}, newest first. Never OFFSET. */
    public List<MessageRow> findBefore(UUID channelId, long before, int limit) {
        return jdbc.sql("""
                        select id, channel_id, author_id, created_seq, body, version, created_at
                        from messages
                        where channel_id = :channelId and created_seq < :before
                        order by created_seq desc
                        limit :limit""")
                .param("channelId", channelId)
                .param("before", before)
                .param("limit", limit)
                .query((rs, row) -> new MessageRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("channel_id", UUID.class),
                        rs.getObject("author_id", UUID.class),
                        rs.getLong("created_seq"),
                        rs.getString("body"),
                        rs.getInt("version"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }
}
