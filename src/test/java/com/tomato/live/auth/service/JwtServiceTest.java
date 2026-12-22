package com.tomato.live.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


import com.tomato.live.auth.config.JwtProperties;
import com.tomato.live.auth.model.Role;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-at-least-32-bytes-long!";
    private static final Duration TTL = Duration.ofHours(24);
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    private final JwtService jwt = new JwtService(
            new JwtProperties(SECRET, TTL), Clock.fixed(NOW, ZoneOffset.UTC));

    private static JwtDecoder decoderFor(String secret) {
        var key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }

    @Test
    void issuedTokenCarriesSubjectRoleAndActorId() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        Jwt decoded = decoderFor(SECRET).decode(jwt.issue(userId, Role.RIDER, riderId));

        assertThat(decoded.getSubject()).isEqualTo(userId.toString());
        assertThat(decoded.getClaimAsString("role")).isEqualTo("RIDER");
        assertThat(decoded.getClaimAsString("actor_id")).isEqualTo(riderId.toString());
        assertThat(decoded.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    void tokenIsIssuedNowAndExpiresAfterTheTtl() {
        Jwt decoded = decoderFor(SECRET).decode(jwt.issue(UUID.randomUUID(), Role.CUSTOMER, UUID.randomUUID()));

        assertThat(decoded.getIssuedAt()).isEqualTo(NOW);
        assertThat(decoded.getExpiresAt()).isEqualTo(NOW.plus(TTL));
    }

    @Test
    void tokenSignedWithOurSecretFailsVerificationWithAnotherSecret() {
        String token = jwt.issue(UUID.randomUUID(), Role.RESTAURANT, UUID.randomUUID());

        assertThatThrownBy(() -> decoderFor("a-completely-different-secret-of-32-bytes+").decode(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void secretShorterThan32BytesIsRejectedAtStartup() {
        assertThatThrownBy(() -> new JwtProperties("too-short", TTL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32");
    }

    @Test
    void nonPositiveTtlIsRejected() {
        assertThatThrownBy(() -> new JwtProperties(SECRET, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
