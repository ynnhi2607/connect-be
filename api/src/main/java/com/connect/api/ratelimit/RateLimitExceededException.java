package com.connect.api.ratelimit;

import java.time.Duration;

/** Answered with 429, {@code code: rate_limited} and a {@code Retry-After} header (whole seconds). */
public final class RateLimitExceededException extends RuntimeException {

    private final Duration retryAfter;

    RateLimitExceededException(Duration retryAfter) {
        super("Too many requests", null, false, false);
        this.retryAfter = retryAfter;
    }

    /** Rounded up, at least one second (the header has no fractions). */
    public long retryAfterSeconds() {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }
}
