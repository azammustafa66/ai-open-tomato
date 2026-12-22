package com.tomato.live.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The Gemini agent exists only with a key, and building it needs no network. */
class SupportConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(UserConfigurations.of(SupportConfig.class));

    @Test
    void noKeyMeansNoGeminiAgent() {
        runner.run(context -> assertThat(context).doesNotHaveBean(GeminiSupportAgent.class));
        runner.withPropertyValues("tomato.support.gemini.api-key=   ")
                .run(context -> assertThat(context).doesNotHaveBean(GeminiSupportAgent.class));
    }

    @Test
    void aKeyBuildsTheGeminiAgent() {
        runner.withPropertyValues("tomato.support.gemini.api-key=test-key-not-real")
                .run(context -> assertThat(context).hasSingleBean(GeminiSupportAgent.class));
    }

    @Test
    void theDefaultsAreTheAgreedThresholds() {
        runner.run(context -> {
            SupportProperties properties = context.getBean(SupportProperties.class);
            assertThat(properties.paymentPendingAfter()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.kitchenDelayAfter()).isEqualTo(Duration.ofMinutes(20));
            assertThat(properties.unassignedAfter()).isEqualTo(Duration.ofMinutes(2));
            assertThat(properties.gemini().model()).isEqualTo("gemini-3.5-flash-lite");
            assertThat(properties.gemini().timeout()).isEqualTo(Duration.ofSeconds(20));
            assertThat(properties.gemini().configured()).isFalse();
        });
    }
}
