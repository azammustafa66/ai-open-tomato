package com.tomato.live.auth.security;

import com.tomato.live.auth.dto.CurrentActor;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** An authenticated request: principal is the {@link CurrentActor}, single authority {@code ROLE_<role>}. */
final class ActorAuthenticationToken extends AbstractAuthenticationToken {

    private final CurrentActor actor;
    private final transient Jwt jwt;

    ActorAuthenticationToken(CurrentActor actor, Jwt jwt) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + actor.role().name())));
        this.actor = actor;
        this.jwt = jwt;
        setAuthenticated(true);
    }

    @Override
    public CurrentActor getPrincipal() {
        return actor;
    }

    @Override
    public Jwt getCredentials() {
        return jwt;
    }

    @Override
    public String getName() {
        return actor.userId().toString();
    }
}
