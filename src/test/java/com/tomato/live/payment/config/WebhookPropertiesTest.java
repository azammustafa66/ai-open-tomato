package com.tomato.live.payment.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class WebhookPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WebhookProperties.class)
    static class Binding {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void aMissingSecretIsRejected(String secret) {
        assertThatThrownBy(() -> new WebhookProperties(secret))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TOMATO_WEBHOOK_SECRET");
    }

    @Test
    void startupFailsWhenTheSecretIsNotConfigured() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void startupFailsWhenTheSecretIsBlank() {
        runner.withPropertyValues("tomato.webhook.secret=").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void theConfiguredSecretIsBound() {
        runner.withPropertyValues("tomato.webhook.secret=whsec_aiopen_r2_test")
                .run(context -> assertThat(context.getBean(WebhookProperties.class).secret())
                        .isEqualTo("whsec_aiopen_r2_test"));
    }
}
