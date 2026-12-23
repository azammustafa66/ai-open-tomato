package com.tomato.live.support.config;

import com.tomato.live.support.service.DelayClassifier;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tomato.support.*}: the {@link DelayClassifier} thresholds, the background sweep, and the Gemini time
 * limit. The Gemini key and model are Spring AI's own {@code spring.ai.google.genai.*} settings.
 */
@ConfigurationProperties("tomato.support")
public record SupportProperties(
        @DefaultValue("5m") Duration paymentPendingAfter,
        @DefaultValue("20m") Duration kitchenDelayAfter,
        @DefaultValue("2m") Duration unassignedAfter,
        @DefaultValue("60s") Duration riderDelayGrowth,
        @DefaultValue("30s") Duration sweepInterval,
        @DefaultValue("true") boolean sweepEnabled,
        @DefaultValue("500") int sweepBatch,
        @DefaultValue("500") int lateOrdersLimit,
        @DefaultValue Gemini gemini) {

    public SupportProperties {
        requirePositive(paymentPendingAfter, "payment-pending-after");
        requirePositive(kitchenDelayAfter, "kitchen-delay-after");
        requirePositive(unassignedAfter, "unassigned-after");
        requirePositive(riderDelayGrowth, "rider-delay-growth");
        requirePositive(sweepInterval, "sweep-interval");
        if (sweepBatch <= 0 || lateOrdersLimit <= 0) {
            throw new IllegalArgumentException("tomato.support.sweep-batch and late-orders-limit must be > 0");
        }
    }

    /** {@code tomato.support.gemini.*}: past {@code timeout} an answer comes from the rules instead. */
    public record Gemini(@DefaultValue("45s") Duration timeout) {

        public Gemini {
            requirePositive(timeout, "gemini.timeout");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException("tomato.support." + name + " must be a positive duration");
        }
    }
}
