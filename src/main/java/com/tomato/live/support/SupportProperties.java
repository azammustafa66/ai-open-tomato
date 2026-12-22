package com.tomato.live.support;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tomato.support.*}: the {@link DelayClassifier} thresholds, the background sweep, and Gemini. With no
 * {@code GEMINI_API_KEY} every answer comes from the rules.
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

    /** {@code tomato.support.gemini.*}: key (env {@code GEMINI_API_KEY}), model and the per-answer time limit. */
    public record Gemini(
            @DefaultValue("") String apiKey,
            @DefaultValue("gemini-3.5-flash-lite") String model,
            @DefaultValue("20s") Duration timeout) {

        public Gemini {
            apiKey = apiKey == null ? "" : apiKey.strip();
            if (model == null || model.isBlank()) {
                throw new IllegalArgumentException("tomato.support.gemini.model must not be blank");
            }
            requirePositive(timeout, "gemini.timeout");
        }

        public boolean configured() {
            return !apiKey.isEmpty();
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException("tomato.support." + name + " must be a positive duration");
        }
    }
}
