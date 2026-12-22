package com.tomato.live.tracking.config;

import static org.assertj.core.api.Assertions.assertThat;


import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class TrackingPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TrackingProperties.class)
    static class Binding {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void defaultsAreTwentyKmhFifteenSecondHeartbeatThirtyMinuteTimeout() {
        runner.run(context -> {
            TrackingProperties properties = context.getBean(TrackingProperties.class);
            assertThat(properties.avgSpeedKmh()).isEqualTo(20.0);
            assertThat(properties.heartbeatInterval()).isEqualTo(Duration.ofSeconds(15));
            assertThat(properties.emitterTimeout()).isEqualTo(Duration.ofMinutes(30));
        });
    }

    @Test
    void valuesAreBound() {
        runner.withPropertyValues("tomato.tracking.avg-speed-kmh=35.5", "tomato.tracking.heartbeat-interval=200ms",
                        "tomato.tracking.emitter-timeout=2m")
                .run(context -> {
                    TrackingProperties properties = context.getBean(TrackingProperties.class);
                    assertThat(properties.avgSpeedKmh()).isEqualTo(35.5);
                    assertThat(properties.heartbeatInterval()).isEqualTo(Duration.ofMillis(200));
                    assertThat(properties.emitterTimeout()).isEqualTo(Duration.ofMinutes(2));
                });
    }

    @ParameterizedTest
    @CsvSource({
        "0, 15s, 30m, AVG_SPEED_KMH",
        "-3, 15s, 30m, AVG_SPEED_KMH",
        "NaN, 15s, 30m, AVG_SPEED_KMH",
        "Infinity, 15s, 30m, AVG_SPEED_KMH",
        "20, 0s, 30m, heartbeat-interval",
        "20, -1s, 30m, heartbeat-interval",
        "20, 15s, 0s, emitter-timeout"})
    void invalidValuesFailStartup(String speed, String heartbeat, String timeout, String named) {
        runner.withPropertyValues("tomato.tracking.avg-speed-kmh=" + speed,
                        "tomato.tracking.heartbeat-interval=" + heartbeat, "tomato.tracking.emitter-timeout=" + timeout)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(named));
    }
}
