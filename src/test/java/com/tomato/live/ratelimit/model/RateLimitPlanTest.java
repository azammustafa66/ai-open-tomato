package com.tomato.live.ratelimit.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.local.LocalBucketBuilder;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Each plan's bucket on a hand-driven clock: burst size, then one token back after one refill step. */
class RateLimitPlanTest {

    /** A clock the test moves by hand, so refill is exact and the test never sleeps. */
    private static final class ManualClock implements TimeMeter {
        private long nanos;

        void advance(Duration by) {
            nanos += by.toNanos();
        }

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }
    }

    private static Bucket localBucket(RateLimitPlan plan, ManualClock clock) {
        LocalBucketBuilder builder = Bucket.builder().withCustomTimePrecision(clock);
        for (Bandwidth limit : plan.configuration().getBandwidths()) {
            builder.addLimit(limit);
        }
        return builder.build();
    }

    static Stream<Arguments> plans() {
        return Stream.of(
                Arguments.of(RateLimitPlan.USER, 50, Duration.ofMillis(100)),
                Arguments.of(RateLimitPlan.REGISTER, 20, Duration.ofSeconds(3)),
                Arguments.of(RateLimitPlan.LOGIN, 5, Duration.ofMinutes(3)));
    }

    @ParameterizedTest
    @MethodSource("plans")
    void burstIsTheCapacityThenOneTokenComesBackPerRefillStep(RateLimitPlan plan, int burst, Duration perToken) {
        ManualClock clock = new ManualClock();
        Bucket bucket = localBucket(plan, clock);

        for (int i = 0; i < burst; i++) {
            assertThat(bucket.tryConsume(1)).as("request %d of the burst", i + 1).isTrue();
        }
        assertThat(bucket.tryConsume(1)).as("one past the burst").isFalse();

        clock.advance(perToken.minusNanos(1));
        assertThat(bucket.tryConsume(1)).as("just before a token is back").isFalse();
        clock.advance(Duration.ofNanos(1));
        assertThat(bucket.tryConsume(1)).as("one token back after one step").isTrue();
        assertThat(bucket.tryConsume(1)).isFalse();
    }

    @Test
    void anIdleBucketRefillsOnlyUpToItsCapacity() {
        ManualClock clock = new ManualClock();
        Bucket bucket = localBucket(RateLimitPlan.USER, clock);

        clock.advance(Duration.ofHours(1));

        assertThat(bucket.getAvailableTokens()).isEqualTo(50);
    }

    @Test
    void keysAreNamespacedPerPlanAndNeverHoldTheRawSubject() {
        String email = "someone@example.com";

        String loginKey = RateLimitPlan.LOGIN.key(email);

        assertThat(loginKey).startsWith("rate-limit:login:").doesNotContain(email).doesNotContain("someone");
        assertThat(loginKey).isEqualTo(RateLimitPlan.LOGIN.key(email));
        assertThat(RateLimitPlan.REGISTER.key(email)).startsWith("rate-limit:register:").isNotEqualTo(loginKey);
        assertThat(RateLimitPlan.LOGIN.key("other@example.com")).isNotEqualTo(loginKey);
    }
}
