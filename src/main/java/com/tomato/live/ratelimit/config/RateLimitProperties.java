package com.tomato.live.ratelimit.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tomato.rate-limit.*}: {@code enabled} turns limiting on (default); {@code redis-timeout} is the
 * longest one bucket call may take before the request is let through without a check.
 */
@ConfigurationProperties("tomato.rate-limit")
record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("250ms") Duration redisTimeout) {

    RateLimitProperties {
        if (redisTimeout.isNegative() || redisTimeout.isZero()) {
            throw new IllegalArgumentException("tomato.rate-limit.redis-timeout must be positive");
        }
    }
}
