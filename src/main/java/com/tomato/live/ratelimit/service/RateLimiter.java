package com.tomato.live.ratelimit.service;

import com.tomato.live.common.exception.TooManyRequestsException;
import com.tomato.live.ratelimit.model.RateLimitDecision;
import com.tomato.live.ratelimit.model.RateLimitPlan;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.modulith.NamedInterface;

/**
 * Takes one token from a subject's bucket in Redis. Bucket4j updates the bucket with compare-and-set, so
 * concurrent requests on several instances never spend the same token twice. If Redis fails or is slow the
 * request is allowed: rate limiting must never take the API down with it. After a few failures in a row
 * Redis is skipped for a while, so an outage costs neither a timeout per request nor a log line per request.
 */
@Slf4j
@NamedInterface("api")
public class RateLimiter {

    private static final long NANOS_PER_SECOND = Duration.ofSeconds(1).toNanos();
    /** Failures in a row that make the limiter stop asking Redis. */
    static final int FAILURES_BEFORE_SKIPPING = 3;
    /** How long requests go unchecked before Redis is tried again. */
    static final Duration SKIP_REDIS_FOR = Duration.ofSeconds(10);

    private final ProxyManager<String> buckets;
    private final boolean enabled;
    private final Clock clock;
    private final AtomicInteger failuresInARow = new AtomicInteger();
    private final AtomicReference<Instant> skipRedisUntil = new AtomicReference<>(Instant.MIN);

    public RateLimiter(ProxyManager<String> buckets, boolean enabled, Clock clock) {
        this.buckets = buckets;
        this.enabled = enabled;
        this.clock = clock;
    }

    /** Takes a token if there is one; never throws. */
    public RateLimitDecision tryAcquire(RateLimitPlan plan, String subject) {
        if (!enabled || redisSkipped()) {
            return RateLimitDecision.unchecked();
        }
        try {
            ConsumptionProbe probe = bucket(plan, subject).tryConsumeAndReturnRemaining(1);
            failuresInARow.set(0);
            return probe.isConsumed()
                    ? RateLimitDecision.allowed(probe.getRemainingTokens())
                    : RateLimitDecision.rejected(Duration.ofNanos(probe.getNanosToWaitForRefill()));
        } catch (RuntimeException | LinkageError e) {
            recordFailure(plan, e);
            return RateLimitDecision.unchecked();
        }
    }

    /** Takes a token, or throws a 429 {@link TooManyRequestsException} saying how long to wait. */
    public void enforce(RateLimitPlan plan, String subject) {
        RateLimitDecision decision = tryAcquire(plan, subject);
        if (!decision.allowed()) {
            throw new TooManyRequestsException(wholeSecondsAtLeastOne(decision.retryAfter()));
        }
    }

    /**
     * Gives one token back, never above the bucket's capacity; never throws. Login uses it so that only
     * failed attempts count.
     */
    public void refund(RateLimitPlan plan, String subject) {
        if (!enabled || redisSkipped()) {
            return;
        }
        try {
            bucket(plan, subject).addTokens(1);
            failuresInARow.set(0);
        } catch (RuntimeException | LinkageError e) {
            recordFailure(plan, e);
        }
    }

    /** {@code Retry-After} takes whole seconds; round up so a client that waits that long finds a token. */
    public static long wholeSecondsAtLeastOne(Duration wait) {
        long seconds = (wait.toNanos() + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND;
        return Math.max(1, seconds);
    }

    private BucketProxy bucket(RateLimitPlan plan, String subject) {
        return buckets.getProxy(plan.key(subject), plan::configuration);
    }

    private boolean redisSkipped() {
        return clock.instant().isBefore(skipRedisUntil.get());
    }

    private void recordFailure(RateLimitPlan plan, Throwable e) {
        if (e.getCause() instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        int failures = failuresInARow.incrementAndGet();
        if (failures >= FAILURES_BEFORE_SKIPPING) {
            failuresInARow.set(0);
            skipRedisUntil.set(clock.instant().plus(SKIP_REDIS_FOR));
            log.warn("Rate limiter unavailable {} times in a row (last: {}); allowing all requests unchecked "
                    + "for {} s", failures, e.toString(), SKIP_REDIS_FOR.toSeconds());
        } else if (failures == 1) {
            log.warn("Rate limiter unavailable, allowing {} request: {}", plan, e.toString());
        } else {
            log.debug("Rate limiter unavailable again, allowing {} request: {}", plan, e.toString());
        }
    }
}
