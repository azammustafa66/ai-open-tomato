package com.tomato.live.support.config;

import com.tomato.live.support.agent.GeminiSupportAgent;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Support wiring. Spring AI's Google GenAI auto-configuration builds the Gemini {@link ChatModel} from
 * {@code spring.ai.google.genai.*} ({@code GEMINI_API_KEY} is required); this wraps it with the time limit.
 * No retries: a failed call falls back to the rules at once.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SupportProperties.class)
@EnableScheduling
class SupportConfig {

    /** Picked up by the auto-configured Gemini model in place of its default retrying template. */
    @Bean
    RetryTemplate noRetries() {
        return new RetryTemplate(RetryPolicy.withMaxRetries(0));
    }

    @Bean(destroyMethod = "close")
    GeminiSupportAgent geminiSupportAgent(ChatModel chatModel, SupportProperties properties) {
        return new GeminiSupportAgent(chatModel, properties.gemini().timeout());
    }
}
