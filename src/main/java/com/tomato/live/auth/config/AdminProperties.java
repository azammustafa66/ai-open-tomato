package com.tomato.live.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code tomato.admin.*} from env {@code ADMIN_EMAIL} / {@code ADMIN_PASSWORD}. Both empty means no admin is seeded. */
@ConfigurationProperties("tomato.admin")
public record AdminProperties(String email, String password) {

    @Override
    public String toString() {
        return "AdminProperties[email=" + email + ", password=***]";
    }
}
