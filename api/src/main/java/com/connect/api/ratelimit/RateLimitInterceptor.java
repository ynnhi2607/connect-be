package com.connect.api.ratelimit;

import com.connect.api.security.CurrentUser;
import com.connect.core.messaging.CommandLookup;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Applies {@link RateLimited} before a handler runs. Runs after authentication (so USER buckets use the
 * session's user, never client input) and after request validation of the path, but before any
 * database work, so a flood is turned away cheaply.
 */
@Component
class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter limiter;
    private final CommandLookup commands;
    private final RateLimitProperties properties;

    RateLimitInterceptor(RateLimiter limiter, CommandLookup commands, RateLimitProperties properties) {
        this.limiter = limiter;
        this.commands = commands;
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!properties.enabled() || !(handler instanceof HandlerMethod method)) {
            return true;
        }
        var limits = AnnotatedElementUtils.findMergedRepeatableAnnotations(method.getMethod(), RateLimited.class);
        if (limits.isEmpty()) {
            return true;
        }
        Optional<UUID> user = currentUser();
        Optional<UUID> channel = pathUuid(request, "channelId");
        if (limits.stream().anyMatch(RateLimited::skipReplays) && isReplay(request, user, channel)) {
            return true;
        }
        for (RateLimited limit : limits) {
            Optional<String> subject = switch (limit.scope()) {
                case USER -> user.map(UUID::toString);
                case IP -> Optional.ofNullable(request.getRemoteAddr());
                case CHANNEL -> channel.map(UUID::toString);
            };
            if (subject.isEmpty()) {
                continue;
            }
            RateLimiter.Decision decision = limiter.charge(limit.value(), subject.get());
            if (!decision.allowed()) {
                throw new RateLimitExceededException(decision.retryAfter());
            }
        }
        return true;
    }

    private boolean isReplay(HttpServletRequest request, Optional<UUID> user, Optional<UUID> channel) {
        String key = request.getHeader("Idempotency-Key");
        if (key == null || user.isEmpty() || channel.isEmpty()) {
            return false;
        }
        try {
            return commands.isCommitted(user.get(), channel.get(), UUID.fromString(key));
        } catch (IllegalArgumentException malformed) {
            return false; // the handler rejects it with 400
        }
    }

    private static Optional<UUID> currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof CurrentUser user
                ? Optional.of(user.id())
                : Optional.empty();
    }

    @SuppressWarnings("unchecked")
    private static Optional<UUID> pathUuid(HttpServletRequest request, String name) {
        var variables = (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (variables == null || variables.get(name) == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(variables.get(name)));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
