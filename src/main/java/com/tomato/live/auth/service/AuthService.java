package com.tomato.live.auth.service;

import com.tomato.live.auth.config.JwtProperties;
import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.dto.LoginRequest;
import com.tomato.live.auth.dto.RegisterRequest;
import com.tomato.live.auth.dto.TokenResponse;
import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.validation.EmailAddresses;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.ratelimit.model.RateLimitPlan;
import com.tomato.live.ratelimit.service.RateLimiter;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Email/password accounts. BCrypt runs outside the transaction; the user and its rider/restaurant row commit together.
 * Login tries are limited per email before any BCrypt check, so guessing one account's password is slow from any IP.
 */
@Service
public class AuthService {

    static final String EMAIL_TAKEN = "EMAIL_TAKEN";
    static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    private static final String INVALID_CREDENTIALS_DETAIL = "Email or password is incorrect";

    private final UserAccounts accounts;
    private final RiderRegistry riders;
    private final RestaurantDirectory restaurants;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final JwtProperties jwtProperties;
    private final TransactionTemplate transactions;
    private final RateLimiter rateLimiter;
    /** Compared against when the email is unknown, so both failures cost one BCrypt check. */
    private final String dummyHash;

    AuthService(UserAccounts accounts, RiderRegistry riders, RestaurantDirectory restaurants, PasswordEncoder encoder,
            JwtService jwt, JwtProperties jwtProperties, TransactionTemplate transactions, RateLimiter rateLimiter) {
        this.accounts = accounts;
        this.riders = riders;
        this.restaurants = restaurants;
        this.encoder = encoder;
        this.jwt = jwt;
        this.jwtProperties = jwtProperties;
        this.transactions = transactions;
        this.rateLimiter = rateLimiter;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public TokenResponse register(RegisterRequest request) {
        String email = EmailAddresses.normalize(request.email());
        Role role = request.parsedRole();
        String hash = encoder.encode(request.password());
        CurrentActor actor = transactions.execute(status -> {
            UUID userId = accounts.createWithPassword(email, hash, role)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, EMAIL_TAKEN,
                            "An account with this email already exists"));
            return new CurrentActor(userId, role, createActorRow(userId, role, request));
        });
        return tokenFor(actor);
    }

    public TokenResponse login(LoginRequest request) {
        String email = EmailAddresses.normalize(request.email());
        rateLimiter.enforce(RateLimitPlan.LOGIN, email);
        var stored = accounts.findCredentials(email);
        String hash = stored.map(UserAccounts.StoredCredentials::passwordHash).orElse(dummyHash);
        boolean matches = encoder.matches(request.password(), hash);
        if (stored.isEmpty() || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS, INVALID_CREDENTIALS_DETAIL);
        }
        rateLimiter.refund(RateLimitPlan.LOGIN, email);
        UserAccounts.StoredCredentials user = stored.get();
        return tokenFor(new CurrentActor(user.id(), user.role(), actorIdOf(user.id(), user.role())));
    }

    private UUID createActorRow(UUID userId, Role role, RegisterRequest request) {
        return switch (role) {
            case RIDER -> riders.register(userId, request.riderCapacity());
            case RESTAURANT -> restaurants.register(userId, request.name().strip(), request.location().toGeoPoint());
            case CUSTOMER, ADMIN -> userId;
        };
    }

    private UUID actorIdOf(UUID userId, Role role) {
        return switch (role) {
            case RIDER -> riders.findIdByUserId(userId).orElseThrow(() -> missingActorRow(userId, role));
            case RESTAURANT -> restaurants.findIdByUserId(userId).orElseThrow(() -> missingActorRow(userId, role));
            case CUSTOMER, ADMIN -> userId;
        };
    }

    private static IllegalStateException missingActorRow(UUID userId, Role role) {
        return new IllegalStateException(role + " user " + userId + " has no " + role.name().toLowerCase(java.util.Locale.ROOT) + " row");
    }

    private TokenResponse tokenFor(CurrentActor actor) {
        String token = jwt.issue(actor.userId(), actor.role(), actor.actorId());
        return new TokenResponse(token, TokenResponse.BEARER, jwtProperties.ttl().toSeconds(),
                actor.userId(), actor.role(), actor.actorId());
    }
}
