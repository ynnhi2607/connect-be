package com.connect.core.identity.repository;

import com.connect.core.identity.dto.Avatar;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AvatarRepository {

    private final JdbcClient jdbc;

    public AvatarRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Avatar> find(UUID userId) {
        return jdbc.sql("SELECT content_type, image, updated_at FROM user_avatars WHERE user_id = :userId")
                .param("userId", userId)
                .query((rs, row) -> new Avatar(rs.getString("content_type"), rs.getBytes("image"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** Version of the user's avatar without loading the image, for profiles. */
    public Optional<Long> version(UUID userId) {
        return jdbc.sql("SELECT updated_at FROM user_avatars WHERE user_id = :userId")
                .param("userId", userId)
                .query((rs, row) -> rs.getObject("updated_at", OffsetDateTime.class).toInstant().toEpochMilli())
                .optional();
    }

    public void save(UUID userId, String contentType, byte[] image, Instant now) {
        jdbc.sql("""
                INSERT INTO user_avatars (user_id, content_type, image, updated_at)
                VALUES (:userId, :contentType, :image, :now)
                ON CONFLICT (user_id) DO UPDATE
                SET content_type = EXCLUDED.content_type, image = EXCLUDED.image, updated_at = EXCLUDED.updated_at
                """)
                .param("userId", userId)
                .param("contentType", contentType)
                .param("image", image)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    public void delete(UUID userId) {
        jdbc.sql("DELETE FROM user_avatars WHERE user_id = :userId").param("userId", userId).update();
    }
}
