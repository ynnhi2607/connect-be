package com.connect.api.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sessions live in Redis, so while Redis is down no authenticated request can be served. Instead of a
 * generic 500 after a long hang, requests fail fast (bounded by the Redis command timeout) with 503,
 * {@code code: service_unavailable} and {@code Retry-After}; clients back off and retry, and nothing is
 * lost because durable writes go to PostgreSQL. Sits outside the session filter to catch its failures.
 */
public class RedisUnavailableFilter extends OncePerRequestFilter {

    static final int RETRY_AFTER_SECONDS = 5;
    private static final Logger log = LoggerFactory.getLogger(RedisUnavailableFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (RuntimeException | ServletException failure) {
            if (!isRedisOutage(failure) || response.isCommitted()) {
                throw failure;
            }
            log.warn("Redis unavailable while serving {} {}: {}", request.getMethod(), request.getRequestURI(),
                    failure.getMessage());
            response.resetBuffer();
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader("Retry-After", Integer.toString(RETRY_AFTER_SECONDS));
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write("""
                    {"type":"urn:connect:problem:service_unavailable","title":"Service Unavailable","status":503,\
                    "detail":"A dependency is temporarily unavailable. Please retry shortly.",\
                    "code":"service_unavailable","requestId":"%s"}""".formatted(RequestIdFilter.currentRequestId(request)));
        }
    }

    static boolean isRedisOutage(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RedisConnectionFailureException || cause instanceof RedisSystemException
                    || (cause instanceof QueryTimeoutException && cause.getMessage() != null
                            && cause.getMessage().toLowerCase(Locale.ROOT).contains("redis"))
                    || cause.getClass().getName().startsWith("io.lettuce.core.RedisCommandTimeoutException")
                    || cause.getClass().getName().startsWith("io.lettuce.core.RedisConnectionException")) {
                return true;
            }
        }
        return false;
    }
}
