package com.tomato.live.location.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code tomato.location.offline-seconds} (env {@code RIDER_OFFLINE_SECONDS}): silence after which a rider is offline. */
@ConfigurationProperties("tomato.location")
public record LocationProperties(@DefaultValue("60") int offlineSeconds) {

    public LocationProperties {
        if (offlineSeconds <= 0) {
            throw new IllegalArgumentException("RIDER_OFFLINE_SECONDS must be > 0, got " + offlineSeconds);
        }
    }

    public Duration offline() {
        return Duration.ofSeconds(offlineSeconds);
    }
}
