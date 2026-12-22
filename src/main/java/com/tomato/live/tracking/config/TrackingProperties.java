package com.tomato.live.tracking.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tomato.tracking.*}: average rider speed for the ETA (env {@code AVG_SPEED_KMH}), the SSE heartbeat
 * interval and the emitter timeout. A bad value fails startup.
 */
@ConfigurationProperties("tomato.tracking")
public record TrackingProperties(
        @DefaultValue("20") double avgSpeedKmh,
        @DefaultValue("15s") Duration heartbeatInterval,
        @DefaultValue("30m") Duration emitterTimeout) {

    public TrackingProperties {
        if (!(avgSpeedKmh > 0) || Double.isInfinite(avgSpeedKmh)) {
            throw new IllegalArgumentException("AVG_SPEED_KMH must be a finite number > 0, got " + avgSpeedKmh);
        }
        requirePositive("tomato.tracking.heartbeat-interval", heartbeatInterval);
        requirePositive("tomato.tracking.emitter-timeout", emitterTimeout);
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be > 0, got " + value);
        }
    }
}
