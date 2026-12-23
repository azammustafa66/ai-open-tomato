package com.tomato.live.ratelimit.model;

import java.time.Duration;
import org.springframework.modulith.NamedInterface;

/**
 * Whether one request may go ahead. {@code remaining} is the tokens left after it, or
 * {@link #UNKNOWN_REMAINING} when no bucket was checked (limiter off, or Redis failing and the request
 * let through). {@code retryAfter} is how long until a token is back, zero when allowed.
 */
@NamedInterface("api")
public record RateLimitDecision(boolean allowed, long remaining, Duration retryAfter) {

    public static final long UNKNOWN_REMAINING = -1;

    public static RateLimitDecision allowed(long remaining) {
        return new RateLimitDecision(true, remaining, Duration.ZERO);
    }

    public static RateLimitDecision unchecked() {
        return new RateLimitDecision(true, UNKNOWN_REMAINING, Duration.ZERO);
    }

    public static RateLimitDecision rejected(Duration retryAfter) {
        return new RateLimitDecision(false, 0, retryAfter);
    }

    public boolean remainingKnown() {
        return remaining != UNKNOWN_REMAINING;
    }
}
