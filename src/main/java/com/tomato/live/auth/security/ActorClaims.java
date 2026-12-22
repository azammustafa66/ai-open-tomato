package com.tomato.live.auth.security;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.service.JwtService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Checks and reads the app's claims. The validator runs inside the decoder, so a token with a missing
 * or malformed {@code sub}, {@code role}, {@code actor_id} or {@code exp} is a 401 like any bad token,
 * and the converter can then parse them without failing.
 */
public final class ActorClaims {

    private ActorClaims() {}

    public static final OAuth2TokenValidator<Jwt> VALIDATOR = jwt -> parse(jwt).isPresent() && jwt.getExpiresAt() != null
            ? OAuth2TokenValidatorResult.success()
            : OAuth2TokenValidatorResult.failure(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_TOKEN, "Token is missing sub, role, actor_id or exp", null));

    public static final Converter<Jwt, AbstractAuthenticationToken> CONVERTER = jwt -> new ActorAuthenticationToken(
            parse(jwt).orElseThrow(() -> new IllegalStateException("Validated token has invalid claims")), jwt);

    static Optional<CurrentActor> parse(Jwt jwt) {
        try {
            UUID userId = UUID.fromString(jwt.getSubject());
            Role role = Role.valueOf(jwt.getClaimAsString(JwtService.ROLE_CLAIM));
            UUID actorId = UUID.fromString(jwt.getClaimAsString(JwtService.ACTOR_ID_CLAIM));
            return Optional.of(new CurrentActor(userId, role, actorId));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
