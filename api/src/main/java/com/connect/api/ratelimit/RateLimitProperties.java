package com.connect.api.ratelimit;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Token-bucket policies.
 *
 * @param degradedFactor share of each policy a single node allows while Redis is unavailable and the
 *                       node falls back to its local buckets (conservative: with N nodes the cluster
 *                       allows at most N times this share)
 */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("0.5") double degradedFactor,
        Map<String, Policy> policies) {

    public RateLimitProperties {
        policies = policies == null ? Map.of() : Map.copyOf(policies);
    }

    /**
     * @param capacity  burst size (tokens in a full bucket)
     * @param perSecond sustained rate (tokens added per second)
     */
    public record Policy(int capacity, double perSecond) {

        Policy scaled(double factor) {
            return new Policy(Math.max(1, (int) Math.floor(capacity * factor)), perSecond * factor);
        }
    }
}
