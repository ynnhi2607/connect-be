package com.connect.api.ratelimit;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Cluster-wide buckets in Redis. One Lua script refills, checks and takes atomically, using Redis's own
 * clock ({@code TIME}) so nodes with skewed clocks agree. A bucket expires once it would be full again.
 */
@Component
class RedisTokenBuckets implements TokenBuckets {

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final RedisScript<List<Long>> TAKE = (RedisScript) RedisScript.of("""
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local state = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(state[1])
            local ts = tonumber(state[2])
            if tokens == nil then
              tokens = capacity
              ts = now
            end
            tokens = math.min(capacity, tokens + math.max(0, now - ts) * rate)
            local wait = 0
            if tokens >= 1 then
              tokens = tokens - 1
            else
              wait = math.ceil((1 - tokens) / rate)
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', now)
            redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / rate) + 1000)
            return {wait}""", List.class);

    private final StringRedisTemplate redis;

    RedisTokenBuckets(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long take(String key, RateLimitProperties.Policy policy) {
        List<Long> result = redis.execute(TAKE, List.of("ratelimit:" + key), Integer.toString(policy.capacity()),
                Double.toString(policy.perSecond() / 1000.0));
        return result == null || result.isEmpty() ? 0 : result.getFirst();
    }
}
