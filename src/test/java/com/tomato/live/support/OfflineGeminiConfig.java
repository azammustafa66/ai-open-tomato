package com.tomato.live.support;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Tests never call Google: this model fails every call, so each answer takes the rules fallback. The
 * auto-configured Gemini model still starts (with the dummy key from config/application.properties).
 */
@TestConfiguration(proxyBeanMethods = false)
public class OfflineGeminiConfig {

    @Bean
    @Primary
    ChatModel offlineChatModel() {
        return ScriptedChatModel.failing(new IllegalStateException("No Gemini in tests"));
    }
}
