package com.connect.api.messaging;

import com.connect.api.support.IntegrationTest.Session;
import com.connect.api.support.TestBrowser;
import java.util.Map;
import java.util.UUID;

public final class MessagingTestSupport {

    private MessagingTestSupport() {
    }

    /** Creates a server owned by {@code owner} and returns its #general channel id. */
    public static String generalChannel(Session owner) {
        return owner.browser().post("/api/v1/servers", Map.of("name", "Chat " + UUID.randomUUID()))
                .assertStatus(201).json().get("channels").get(0).get("id").asString();
    }

    public static TestBrowser.Response send(TestBrowser browser, String channelId, String idempotencyKey, String body) {
        return browser.post("/api/v1/channels/" + channelId + "/messages", Map.of("body", body),
                Map.of("Idempotency-Key", idempotencyKey));
    }

    public static TestBrowser.Response send(TestBrowser browser, String channelId, String body) {
        return send(browser, channelId, UUID.randomUUID().toString(), body);
    }
}
