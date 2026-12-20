package com.connect.api.ratelimit;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestBrowser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Real Redis buckets with tiny policies (its own application context). */
@TestPropertySource(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.policies.message-send.capacity=3",
        "app.rate-limit.policies.message-send.per-second=0.2",
        "app.rate-limit.policies.channel-send.capacity=5",
        "app.rate-limit.policies.channel-send.per-second=0.2",
        "app.rate-limit.policies.auth-login.capacity=3",
        "app.rate-limit.policies.auth-login.per-second=0.1",
        "app.rate-limit.policies.auth-register.capacity=1000",
        "app.rate-limit.policies.auth-register.per-second=100"
})
class RateLimitTests extends IntegrationTest {

    @Test
    void aUserBeyondTheBurstGets429WithRetryAfter() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);

        for (int i = 0; i < 3; i++) {
            send(ana.browser(), channelId, "burst " + i).assertStatus(201);
        }
        TestBrowser.Response limited = send(ana.browser(), channelId, "one too many").assertStatus(429);

        JsonNode problem = limited.json();
        assertThat(problem.get("code").asString()).isEqualTo("rate_limited");
        long retryAfter = Long.parseLong(limited.header("Retry-After").orElseThrow());
        assertThat(retryAfter).isBetween(1L, 10L);
        assertThat(problem.get("retryAfterSeconds").asLong()).isEqualTo(retryAfter);
    }

    @Test
    void retriesWithACommittedIdempotencyKeyAreNotCharged() {
        Session ana = signUp("Ana");
        String channelId = generalChannel(ana);
        String key = UUID.randomUUID().toString();
        send(ana.browser(), channelId, key, "sent once").assertStatus(201);

        for (int i = 0; i < 6; i++) {
            send(ana.browser(), channelId, key, "sent once").assertStatus(200);
        }
        send(ana.browser(), channelId, "still has budget").assertStatus(201);
    }

    @Test
    void aHotChannelIsLimitedAcrossItsWriters() {
        Session owner = signUp("Owner");
        String channelId = generalChannel(owner);
        String serverId = owner.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = owner.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        List<Session> writers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Session writer = signUp("Writer" + i);
            writer.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
            writers.add(writer);
        }

        List<Integer> statuses = new ArrayList<>();
        for (int round = 0; round < 2; round++) {
            for (Session writer : writers) {
                statuses.add(send(writer.browser(), channelId, "round " + round).status());
            }
        }

        assertThat(statuses).as("each writer is under their own limit, the channel is not")
                .filteredOn(status -> status == 201).hasSize(5);
        assertThat(statuses).filteredOn(status -> status == 429).hasSize(1);
    }

    @Test
    void repeatedLoginAttemptsFromOneAddressAreThrottled() {
        TestBrowser browser = browser().primeCsrf();
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            statuses.add(browser.post("/api/v1/auth/login",
                    Map.of("email", uniqueEmail("nobody"), "password", "wrong password")).status());
        }
        assertThat(statuses).startsWith(401, 401, 401).endsWith(429, 429);
    }
}
