package com.connect.api.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

/** The degraded mode: when the shared store fails, a node limits locally and more strictly. */
class RateLimiterTests {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final RateLimitProperties properties = new RateLimitProperties(true, 0.5,
            Map.of("send", new RateLimitProperties.Policy(10, 1)));
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    private final TokenBuckets unavailable = (key, policy) -> {
        throw new RedisConnectionFailureException("redis down");
    };

    @Test
    void fallsBackToLocalBucketsAtTheDegradedShare() {
        RateLimiter limiter = new RateLimiter(unavailable, new LocalTokenBuckets(now::get), properties, clock);

        int allowed = 0;
        RateLimiter.Decision last = null;
        for (int i = 0; i < 10; i++) {
            last = limiter.charge("send", "user-1");
            if (last.allowed()) {
                allowed++;
            }
        }

        assertThat(allowed).as("half of the burst of 10").isEqualTo(5);
        assertThat(last.degraded()).isTrue();
        assertThat(last.retryAfter()).isEqualTo(Duration.ofMillis(2_000));
    }

    @Test
    void localBucketsRefillOverTime() {
        LocalTokenBuckets buckets = new LocalTokenBuckets(now::get);
        RateLimitProperties.Policy policy = new RateLimitProperties.Policy(2, 1);

        assertThat(buckets.take("k", policy)).isZero();
        assertThat(buckets.take("k", policy)).isZero();
        assertThat(buckets.take("k", policy)).isEqualTo(1_000);

        now.addAndGet(1_000);
        assertThat(buckets.take("k", policy)).isZero();
    }

    @Test
    void subjectsHaveSeparateBuckets() {
        RateLimiter limiter = new RateLimiter(unavailable, new LocalTokenBuckets(now::get), properties, clock);
        for (int i = 0; i < 5; i++) {
            limiter.charge("send", "user-1");
        }
        assertThat(limiter.charge("send", "user-1").allowed()).isFalse();
        assertThat(limiter.charge("send", "user-2").allowed()).isTrue();
    }
}
