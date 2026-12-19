package com.connect.api.ratelimit;

/** A store of token buckets. Implementations must take a token atomically. */
interface TokenBuckets {

    /**
     * @return 0 if a token was taken, otherwise how many milliseconds until one is available
     * @throws org.springframework.dao.DataAccessException when the store is unavailable
     */
    long take(String key, RateLimitProperties.Policy policy);
}
