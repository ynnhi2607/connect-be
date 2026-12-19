package com.connect.api.ratelimit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Charges one token from a bucket before the handler runs; an empty bucket answers 429 with
 * {@code Retry-After}. Several annotations on one handler are charged in order (e.g. per user, then per
 * channel). Policies are configured under {@code app.rate-limit.policies.<name>}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(RateLimited.List.class)
public @interface RateLimited {

    /** Policy name, e.g. {@code message-send}. */
    String value();

    /** What the bucket belongs to. */
    Scope scope() default Scope.USER;

    /**
     * Do not charge when the request's {@code Idempotency-Key} already committed in this channel: a
     * retry after a timeout must get its stored result, not a 429.
     */
    boolean skipReplays() default false;

    enum Scope {
        /** The signed-in user. */
        USER,
        /** The client IP (for unauthenticated endpoints such as login). */
        IP,
        /** The {@code channelId} path variable (protects a hot channel from many writers). */
        CHANNEL
    }

    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        RateLimited[] value();
    }
}
