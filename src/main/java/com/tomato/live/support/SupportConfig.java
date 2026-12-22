package com.tomato.live.support;

import com.google.genai.Client;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Support wiring. The Spring AI Google GenAI auto-configuration is excluded in application.yml (it refuses to
 * start without a key); the Gemini agent is built here only when {@code GEMINI_API_KEY} is set, otherwise
 * every answer comes from the rules. No retries: a failed call falls back to the rules at once.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SupportProperties.class)
@EnableScheduling
class SupportConfig {

    @Bean(destroyMethod = "close")
    @ConditionalOnExpression("'${tomato.support.gemini.api-key:}'.trim() != ''")
    GeminiSupportAgent geminiSupportAgent(SupportProperties properties) {
        SupportProperties.Gemini gemini = properties.gemini();
        GoogleGenAiChatModel model = GoogleGenAiChatModel.builder()
                .genAiClient(Client.builder().apiKey(gemini.apiKey()).build())
                .options(GoogleGenAiChatOptions.builder().model(gemini.model()).temperature(0.0).build())
                .toolCallingManager(ToolCallingManager.builder().build())
                .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(0)))
                .build();
        return new GeminiSupportAgent(model, gemini.timeout());
    }
}
