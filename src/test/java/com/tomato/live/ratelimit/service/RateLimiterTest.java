package com.tomato.live.ratelimit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tomato.live.common.exception.TooManyRequestsException;
import com.tomato.live.ratelimit.model.RateLimitDecision;
import com.tomato.live.ratelimit.model.RateLimitPlan;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.lettuce.core.RedisConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** The limiter's decisions without Redis: allowed, rejected with a wait, off, failing open, and refunds. */
class RateLimiterTest {

    private static final String SUBJECT = "user-1";

    @SuppressWarnings("unchecked")
    private final ProxyManager<String> buckets = mock(ProxyManager.class);
    private final BucketProxy bucket = mock(BucketProxy.class);
    private final TestClock clock = new TestClock();

    /** A clock the test moves by hand. */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-12-23T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }

    private RateLimiter limiter(boolean enabled) {
        return new RateLimiter(buckets, enabled, clock);
    }

    private void redisFails() {
        when(buckets.getProxy(any(), any())).thenThrow(new RedisConnectionException("Connection refused"));
    }

    private void bucketAnswers(ConsumptionProbe probe) {
        when(buckets.getProxy(eq(RateLimitPlan.USER.key(SUBJECT)), any())).thenReturn(bucket);
        when(bucket.tryConsumeAndReturnRemaining(anyLong())).thenReturn(probe);
    }

    @Test
    void anAvailableTokenAllowsTheRequestAndReportsWhatIsLeft() {
        bucketAnswers(ConsumptionProbe.consumed(41, 0));

        RateLimitDecision decision = limiter(true).tryAcquire(RateLimitPlan.USER, SUBJECT);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.remaining()).isEqualTo(41);
    }

    @Test
    void anEmptyBucketRejectsWithTheWaitRoundedUpToWholeSeconds() {
        bucketAnswers(ConsumptionProbe.rejected(0, Duration.ofMillis(1_200).toNanos(), 0));
        RateLimiter limiter = limiter(true);

        RateLimitDecision decision = limiter.tryAcquire(RateLimitPlan.USER, SUBJECT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfter()).isEqualTo(Duration.ofMillis(1_200));
        assertThatThrownBy(() -> limiter.enforce(RateLimitPlan.USER, SUBJECT))
                .isInstanceOfSatisfying(TooManyRequestsException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.code()).isEqualTo("RATE_LIMITED");
                    assertThat(e.retryAfterSeconds()).isEqualTo(2);
                });
    }

    @Test
    void aWaitUnderOneSecondStillTellsTheClientToWaitOneSecond() {
        bucketAnswers(ConsumptionProbe.rejected(0, Duration.ofMillis(80).toNanos(), 0));

        assertThatThrownBy(() -> limiter(true).enforce(RateLimitPlan.USER, SUBJECT))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(1));
    }

    @Test
    void whenRedisFailsTheRequestIsAllowed() {
        when(buckets.getProxy(any(), any())).thenThrow(new RedisConnectionException("Connection refused"));
        RateLimiter limiter = limiter(true);

        RateLimitDecision decision = limiter.tryAcquire(RateLimitPlan.USER, SUBJECT);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.remaining()).isEqualTo(RateLimitDecision.UNKNOWN_REMAINING);
        limiter.enforce(RateLimitPlan.LOGIN, "someone@example.com");
    }

    @Test
    void whenTheBucketCallTimesOutTheRequestIsAllowed() {
        when(buckets.getProxy(any(), any())).thenReturn(bucket);
        when(bucket.tryConsumeAndReturnRemaining(anyLong()))
                .thenThrow(new IllegalStateException("request timed out"));

        assertThat(limiter(true).tryAcquire(RateLimitPlan.USER, SUBJECT).allowed()).isTrue();
    }

    @Test
    void turnedOffItAllowsEverythingWithoutTouchingRedis() {
        RateLimiter limiter = limiter(false);

        assertThat(limiter.tryAcquire(RateLimitPlan.USER, SUBJECT).allowed()).isTrue();
        limiter.enforce(RateLimitPlan.LOGIN, "someone@example.com");

        verifyNoInteractions(buckets);
    }

    @Test
    void afterThreeFailuresInARowRedisIsSkippedForTenSeconds() {
        redisFails();
        RateLimiter limiter = limiter(true);

        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire(RateLimitPlan.USER, SUBJECT);
        }
        clock.advance(Duration.ofSeconds(9));
        RateLimitDecision skipped = limiter.tryAcquire(RateLimitPlan.USER, SUBJECT);

        assertThat(skipped.allowed()).isTrue();
        verify(buckets, times(3)).getProxy(any(), any());

        clock.advance(Duration.ofSeconds(1));
        limiter.tryAcquire(RateLimitPlan.USER, SUBJECT);

        verify(buckets, times(4)).getProxy(any(), any());
    }

    @Test
    void aSuccessfulCallResetsTheFailureCount() {
        when(buckets.getProxy(any(), any()))
                .thenThrow(new RedisConnectionException("down"))
                .thenThrow(new RedisConnectionException("down"))
                .thenReturn(bucket)
                .thenThrow(new RedisConnectionException("down"))
                .thenThrow(new RedisConnectionException("down"))
                .thenReturn(bucket);
        when(bucket.tryConsumeAndReturnRemaining(anyLong())).thenReturn(ConsumptionProbe.consumed(10, 0));
        RateLimiter limiter = limiter(true);

        for (int i = 0; i < 6; i++) {
            assertThat(limiter.tryAcquire(RateLimitPlan.USER, SUBJECT).allowed()).isTrue();
        }

        verify(buckets, times(6)).getProxy(any(), any());
    }

    @Test
    void aLinkageErrorFromTheRedisClientAlsoFailsOpen() {
        when(buckets.getProxy(any(), any())).thenThrow(new NoClassDefFoundError("io/lettuce/core/Missing"));

        assertThat(limiter(true).tryAcquire(RateLimitPlan.USER, SUBJECT).allowed()).isTrue();
    }

    @Test
    void anInterruptedWaitFailsOpenAndKeepsTheInterruptFlag() {
        when(buckets.getProxy(any(), any()))
                .thenThrow(new IllegalStateException("wait failed", new InterruptedException()));

        try {
            assertThat(limiter(true).tryAcquire(RateLimitPlan.USER, SUBJECT).allowed()).isTrue();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aRefundPutsOneTokenBack() {
        when(buckets.getProxy(eq(RateLimitPlan.LOGIN.key(SUBJECT)), any())).thenReturn(bucket);

        limiter(true).refund(RateLimitPlan.LOGIN, SUBJECT);

        verify(bucket).addTokens(1);
    }

    @Test
    void aRefundThatFailsIsIgnored() {
        redisFails();

        limiter(true).refund(RateLimitPlan.LOGIN, SUBJECT);

        verify(buckets).getProxy(any(), any());
    }

    @Test
    void turnedOffARefundDoesNotTouchRedis() {
        limiter(false).refund(RateLimitPlan.LOGIN, SUBJECT);

        verifyNoInteractions(buckets);
    }
}
