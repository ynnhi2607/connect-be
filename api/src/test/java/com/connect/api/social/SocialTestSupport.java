package com.connect.api.social;

import com.connect.api.support.IntegrationTest.Session;
import com.connect.api.support.TestBrowser;
import java.util.Map;

public final class SocialTestSupport {

    private SocialTestSupport() {
    }

    public static String username(Session session) {
        return session.browser().get("/api/v1/me").assertStatus(200).json().get("username").asString();
    }

    public static TestBrowser.Response setRelationship(Session actor, Session target, String type) {
        return actor.browser().exchange("PUT", "/api/v1/relationships/" + target.userId(), Map.of("type", type),
                Map.of());
    }

    /** Makes two users friends (request + accept). */
    public static void befriend(Session a, Session b) {
        setRelationship(a, b, "FRIEND").assertStatus(200);
        setRelationship(b, a, "FRIEND").assertStatus(200);
    }

    public static String relationshipType(Session actor, Session other) {
        for (var relationship : actor.browser().get("/api/v1/relationships").assertStatus(200).json()) {
            if (relationship.get("user").get("id").asString().equals(other.userId())) {
                return relationship.get("type").asString();
            }
        }
        return "NONE";
    }
}
