package com.tomato.live.location.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class LocationPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LocationProperties.class)
    static class Binding {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void offlineDefaultsTo60Seconds() {
        runner.run(context -> assertThat(context.getBean(LocationProperties.class).offline())
                .isEqualTo(Duration.ofSeconds(60)));
    }

    @Test
    void offlineSecondsIsBound() {
        runner.withPropertyValues("tomato.location.offline-seconds=90")
                .run(context -> assertThat(context.getBean(LocationProperties.class).offlineSeconds()).isEqualTo(90));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aNonPositiveWindowIsRejected(int seconds) {
        assertThatThrownBy(() -> new LocationProperties(seconds))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RIDER_OFFLINE_SECONDS");
    }

    @Test
    void startupFailsOnANonPositiveWindow() {
        runner.withPropertyValues("tomato.location.offline-seconds=0").run(context -> assertThat(context).hasFailed());
    }
}
