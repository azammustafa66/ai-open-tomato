package com.tomato.live.support.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


import com.tomato.live.support.ScriptedChatModel;
import com.tomato.live.support.agent.GeminiSupportAgent;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryTemplate;

/** The Gemini agent wraps the auto-configured ChatModel; the key is required and nothing is excluded. */
class SupportConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(UserConfigurations.of(SupportConfig.class))
            .withBean(ChatModel.class, () -> ScriptedChatModel.answering("ok"));

    @Test
    void theAgentIsBuiltFromTheContextsChatModel() {
        runner.run(context -> assertThat(context).hasSingleBean(GeminiSupportAgent.class));
    }

    @Test
    void modelCallsAreNeverRetried() {
        runner.run(context -> {
            AtomicInteger attempts = new AtomicInteger();

            assertThatThrownBy(() -> context.getBean(RetryTemplate.class).execute(() -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("model down");
            })).isInstanceOf(RetryException.class);
            assertThat(attempts).hasValue(1);
        });
    }

    @Test
    void theDefaultsAreTheAgreedThresholds() {
        runner.run(context -> {
            SupportProperties properties = context.getBean(SupportProperties.class);
            assertThat(properties.paymentPendingAfter()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.kitchenDelayAfter()).isEqualTo(Duration.ofMinutes(20));
            assertThat(properties.unassignedAfter()).isEqualTo(Duration.ofMinutes(2));
            assertThat(properties.gemini().timeout()).isEqualTo(Duration.ofSeconds(45));
        });
    }

    @Test
    void applicationYamlRequiresTheKeyAndExcludesNoAutoConfiguration() throws IOException {
        List<PropertySource<?>> yaml = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        PropertySource<?> main = yaml.getFirst();

        assertThat(main.getProperty("spring.ai.google.genai.api-key")).hasToString("${GEMINI_API_KEY}");
        assertThat(main.getProperty("spring.ai.google.genai.chat.model"))
                .hasToString("${GEMINI_MODEL:gemini-3.5-flash-lite}");
        assertThat(main.getProperty("spring.autoconfigure.exclude[0]")).isNull();
        assertThat(main.getProperty("tomato.support.gemini.timeout")).hasToString("45s");
    }

    @Test
    void theGeminiTimeoutCanBeSetFromTheEnvironment() {
        runner.withPropertyValues("tomato.support.gemini.timeout=30s").run(context ->
                assertThat(context.getBean(SupportProperties.class).gemini().timeout())
                        .isEqualTo(Duration.ofSeconds(30)));
    }
}
