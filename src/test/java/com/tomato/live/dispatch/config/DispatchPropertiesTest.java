package com.tomato.live.dispatch.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class DispatchPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DispatchProperties.class)
    static class Binding {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void defaultsAreFiveKmThirtySecondsEightWorkers() {
        runner.run(context -> {
            DispatchProperties properties = context.getBean(DispatchProperties.class);
            assertThat(properties.radiusKm()).isEqualTo(5.0);
            assertThat(properties.radiusMeters()).isEqualTo(5_000.0);
            assertThat(properties.offerTtlSeconds()).isEqualTo(30);
            assertThat(properties.workers()).isEqualTo(8);
        });
    }

    @Test
    void valuesAreBound() {
        runner.withPropertyValues("tomato.dispatch.radius-km=2.5", "tomato.dispatch.offer-ttl-seconds=10",
                        "tomato.dispatch.workers=0")
                .run(context -> {
                    DispatchProperties properties = context.getBean(DispatchProperties.class);
                    assertThat(properties.radiusMeters()).isEqualTo(2_500.0);
                    assertThat(properties.offerTtlSeconds()).isEqualTo(10);
                    assertThat(properties.workers()).isZero();
                });
    }

    @ParameterizedTest
    @CsvSource({
        "0, 30, 8, DISPATCH_RADIUS_KM",
        "-1, 30, 8, DISPATCH_RADIUS_KM",
        "NaN, 30, 8, DISPATCH_RADIUS_KM",
        "5, 0, 8, OFFER_TTL_SECONDS",
        "5, 30, -1, DISPATCH_WORKERS"})
    void invalidValuesAreRejected(double radiusKm, int ttl, int workers, String names) {
        assertThatThrownBy(() -> new DispatchProperties(radiusKm, ttl, workers))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(names);
    }

    @Test
    void startupFailsOnAnInvalidValue() {
        runner.withPropertyValues("tomato.dispatch.offer-ttl-seconds=0").run(context -> assertThat(context).hasFailed());
    }
}
