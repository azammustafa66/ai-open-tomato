package com.tomato.live.auth.service;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.tomato.live.auth.config.JwtProperties;
import com.tomato.live.auth.model.Role;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

/**
 * Issues HS256 access tokens. Claims: {@code sub} = users.id, {@code role}, {@code actor_id} = the id
 * the API uses for this actor (rider id, restaurant id, or the user id for customers and admins),
 * {@code iat} and {@code exp}.
 */
@Service
@NamedInterface("api")
public class JwtService {

    public static final String ROLE_CLAIM = "role";
    public static final String ACTOR_ID_CLAIM = "actor_id";

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    JwtService(JwtProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(properties.signingKey()));
    }

    public String issue(UUID userId, Role role, UUID actorId) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(now.plus(properties.ttl()))
                .claim(ROLE_CLAIM, role.name())
                .claim(ACTOR_ID_CLAIM, actorId.toString())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
