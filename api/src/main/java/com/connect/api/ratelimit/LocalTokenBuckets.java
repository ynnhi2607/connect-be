package com.connect.api.ratelimit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * In-memory buckets of this node, used only while Redis is unavailable. Bounded: when too many keys
 * accumulate, the map is cleared (everyone gets a fresh bucket, which errs on the side of allowing).
 */
final class LocalTokenBuckets implements TokenBuckets {

    private static final int MAX_KEYS = 100_000;

    private final Map<String, double[]> buckets = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    LocalTokenBuckets(LongSupplier millisClock) {
        this.clock = millisClock;
    }

    @Override
    public long take(String key, RateLimitProperties.Policy policy) {
        if (buckets.size() > MAX_KEYS) {
            buckets.clear();
        }
        double rate = policy.perSecond() / 1000.0;
        long[] wait = new long[1];
        buckets.compute(key, (k, state) -> {
            long now = clock.getAsLong();
            double tokens = state == null ? policy.capacity() : state[0];
            double ts = state == null ? now : state[1];
            tokens = Math.min(policy.capacity(), tokens + Math.max(0, now - ts) * rate);
            if (tokens >= 1) {
                tokens -= 1;
            } else {
                wait[0] = (long) Math.ceil((1 - tokens) / rate);
            }
            return new double[] {tokens, now};
        });
        return wait[0];
    }
}
