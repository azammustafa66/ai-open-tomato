package com.tomato.live.dispatch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tomato.dispatch.*}: search radius around the restaurant (env {@code DISPATCH_RADIUS_KM}), how long a
 * rider has to accept an offer (env {@code OFFER_TTL_SECONDS}) and how many background workers poll the job
 * queue (env {@code DISPATCH_WORKERS}; 0 turns polling off, as the tests do).
 */
@ConfigurationProperties("tomato.dispatch")
public record DispatchProperties(
        @DefaultValue("5") double radiusKm,
        @DefaultValue("30") int offerTtlSeconds,
        @DefaultValue("8") int workers) {

    private static final double METERS_PER_KM = 1_000.0;

    public DispatchProperties {
        if (!(radiusKm > 0) || Double.isInfinite(radiusKm)) {
            throw new IllegalArgumentException("DISPATCH_RADIUS_KM must be a positive number, got " + radiusKm);
        }
        if (offerTtlSeconds <= 0) {
            throw new IllegalArgumentException("OFFER_TTL_SECONDS must be > 0, got " + offerTtlSeconds);
        }
        if (workers < 0) {
            throw new IllegalArgumentException("DISPATCH_WORKERS must be >= 0, got " + workers);
        }
    }

    public double radiusMeters() {
        return radiusKm * METERS_PER_KM;
    }
}
