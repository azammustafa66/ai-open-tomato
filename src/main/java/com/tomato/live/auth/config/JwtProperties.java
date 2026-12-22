package com.tomato.live.auth.config;

import com.tomato.live.auth.service.JwtService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code tomato.jwt.*}: the HS256 signing secret (env {@code JWT_SECRET}) and token lifetime (env
 * {@code JWT_TTL}). Checked at startup so a weak or missing secret stops the app instead of signing.
 */
@ConfigurationProperties("tomato.jwt")
public record JwtProperties(String secret, Duration ttl) {

    /** RFC 7518 §3.2: an HS256 key must be at least as long as the hash output (256 bits). */
    static final int MIN_SECRET_BYTES = 32;

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "tomato.jwt.secret (JWT_SECRET) must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("tomato.jwt.ttl (JWT_TTL) must be positive");
        }
    }

    byte[] secretBytes() {
        return secret.getBytes(StandardCharsets.UTF_8);
    }

    /** The HS256 key both {@link JwtService} (signing) and the resource server (verifying) use. */
    public SecretKey signingKey() {
        return new SecretKeySpec(secretBytes(), "HmacSHA256");
    }
}
