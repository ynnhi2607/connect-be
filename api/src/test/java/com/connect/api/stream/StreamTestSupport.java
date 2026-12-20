package com.connect.api.stream;

import com.connect.api.support.TestSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

final class StreamTestSupport {

    private StreamTestSupport() {
    }

    static UUID eventId(JdbcClient jdbc, String channelId, long seq) {
        return jdbc.sql("select event_id from channel_events where channel_id = ? and seq = ?")
                .params(UUID.fromString(channelId), seq).query(UUID.class).single();
    }

    static long pending(JdbcClient jdbc, String channelId) {
        return jdbc.sql("select count(*) from outbox where channel_id = ? and published_at is null")
                .param(UUID.fromString(channelId)).query(Long.class).single();
    }

    static long maxAttempts(JdbcClient jdbc, String channelId) {
        return jdbc.sql("select coalesce(max(attempts), 0) from outbox where channel_id = ?")
                .param(UUID.fromString(channelId)).query(Long.class).single();
    }

    static long inboxRows(JdbcClient jdbc, String consumer, UUID eventId) {
        return jdbc.sql("select count(*) from consumer_inbox where consumer_name = ? and event_id = ?")
                .params(consumer, eventId).query(Long.class).single();
    }

    static long messageCount(JdbcClient jdbc, String channelId) {
        return jdbc.sql("select coalesce(max(message_count), 0) from channel_activity where channel_id = ?")
                .param(UUID.fromString(channelId)).query(Long.class).single();
    }

    static boolean isEvent(JsonNode frame) {
        return "event".equals(frame.path("type").asString());
    }

    /**
     * Distinct event sequences in order of first arrival, until {@code expected} distinct ones arrived
     * or the timeout passed. Duplicates are dropped, as the client does.
     */
    static List<Long> distinctSeqs(TestSocket socket, int expected, Duration timeout) {
        Set<Long> seen = new LinkedHashSet<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (seen.size() < expected && System.nanoTime() < deadline) {
            for (JsonNode frame : socket.drain(Duration.ofMillis(200))) {
                if (isEvent(frame)) {
                    seen.add(Long.parseLong(frame.get("event").get("seq").asString()));
                }
            }
        }
        return new ArrayList<>(seen);
    }
}
