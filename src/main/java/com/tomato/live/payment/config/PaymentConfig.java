package com.tomato.live.payment.config;

import com.tomato.live.payment.security.WebhookSignatureVerifier;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WebhookProperties.class)
class PaymentConfig {

    @Bean
    WebhookSignatureVerifier webhookSignatureVerifier(WebhookProperties properties, Clock clock) {
        return new WebhookSignatureVerifier(properties.secretBytes(), clock);
    }
}
