package com.connect.api.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Takes tokens from the shared Redis buckets. If Redis fails, falls back to this node's local buckets
 * with every policy scaled down by {@code degradedFactor}: requests keep working but are limited more
 * strictly per node (an explicit trade-off; the alternative, failing closed, would block all writes
 * during an outage, and failing open would remove abuse protection exactly when the system is weak).
 */
@Component
public class RateLimiter {

    /** The outcome of one charge. */
    public record Decision(boolean allowed, Duration retryAfter, boolean degraded) {
    }

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final long WARN_EVERY_MS = 60_000;

    private final TokenBuckets shared;
    private final TokenBuckets local;
    private final RateLimitProperties properties;
    private final Clock clock;
    private final AtomicLong lastWarning = new AtomicLong();

    @Autowired
    RateLimiter(RedisTokenBuckets shared, RateLimitProperties properties, Clock clock) {
        this(shared, new LocalTokenBuckets(clock::millis), properties, clock);
    }

    RateLimiter(TokenBuckets shared, TokenBuckets local, RateLimitProperties properties, Clock clock) {
        this.shared = shared;
        this.local = local;
        this.properties = properties;
        this.clock = clock;
    }

    /** @throws IllegalArgumentException for an unknown policy (a programming error) */
    public Decision charge(String policyName, String subject) {
        RateLimitProperties.Policy policy = properties.policies().get(policyName);
        if (policy == null) {
            throw new IllegalArgumentException("No rate limit policy '" + policyName + "'");
        }
        String key = policyName + ":" + subject;
        try {
            return decision(shared.take(key, policy), false);
        } catch (DataAccessException unavailable) {
            warn(unavailable);
            return decision(local.take(key, policy.scaled(properties.degradedFactor())), true);
        }
    }

    private static Decision decision(long waitMillis, boolean degraded) {
        return new Decision(waitMillis == 0, Duration.ofMillis(waitMillis), degraded);
    }

    private void warn(DataAccessException unavailable) {
        long now = clock.millis();
        long previous = lastWarning.get();
        if (now - previous > WARN_EVERY_MS && lastWarning.compareAndSet(previous, now)) {
            log.warn("Rate limiter store unavailable, using degraded local buckets: {}", unavailable.getMessage());
        }
    }
}
