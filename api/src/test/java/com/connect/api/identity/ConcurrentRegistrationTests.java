package com.connect.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.core.identity.model.User;
import com.connect.core.identity.repository.UserRepository;
import com.connect.api.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The check-then-insert in registration is racy by nature; correctness must come from the database
 * unique constraint. Requests are released together by a latch to maximise overlap.
 */
class ConcurrentRegistrationTests extends IntegrationTest {

    private static final int CONTENDERS = 12;

    @Autowired
    UserRepository users;

    @Test
    void concurrentRegistrationsForOneEmailCreateExactlyOneAccount() throws Exception {
        String email = uniqueEmail("race");
        var browsers = new ArrayList<com.connect.api.support.TestBrowser>();
        for (int i = 0; i < CONTENDERS; i++) {
            browsers.add(browser().primeCsrf());
        }

        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var browser : browsers) {
                results.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return browser.post("/api/v1/auth/register",
                            Map.of("email", email, "displayName", "Racer", "password", "correct horse")).status();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }

            assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
            assertThat(statuses).filteredOn(status -> status == 409).hasSize(CONTENDERS - 1);
        }
        assertThat(users.findByEmail(User.normalizeEmail(email))).isPresent();
    }
}
