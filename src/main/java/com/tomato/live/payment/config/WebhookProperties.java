package com.tomato.live.payment.config;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code tomato.webhook.secret}: the payment provider's HMAC secret (env {@code TOMATO_WEBHOOK_SECRET};
 * SPEC.md's evaluation uses {@code whsec_aiopen_r2_test}). Checked at startup: there is no default, so a
 * missing secret stops the app instead of accepting unverifiable webhooks.
 */
@ConfigurationProperties("tomato.webhook")
record WebhookProperties(String secret) {

    WebhookProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("tomato.webhook.secret (TOMATO_WEBHOOK_SECRET) must be set");
        }
    }

    byte[] secretBytes() {
        return secret.getBytes(StandardCharsets.UTF_8);
    }

    /** Never print the secret. */
    @Override
    public String toString() {
        return "WebhookProperties[secret=<redacted>]";
    }
}
