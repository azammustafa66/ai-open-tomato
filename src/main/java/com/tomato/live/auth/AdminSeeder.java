package com.tomato.live.auth;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the ADMIN account from {@code ADMIN_EMAIL}/{@code ADMIN_PASSWORD} at startup if that email is not
 * taken yet. An existing account is never changed. Half or invalid configuration stops startup.
 */
@Component
class AdminSeeder implements ApplicationRunner {

    enum Outcome { SKIPPED, CREATED, ALREADY_PRESENT }

    record AdminCredentials(
            @NotBlank @Email @Size(max = RegisterRequest.MAX_EMAIL_LENGTH) String email,
            @NotBlank @StrongPassword String password) {}

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final AdminProperties properties;
    private final UserAccounts accounts;
    private final PasswordEncoder encoder;
    private final Validator validator;

    AdminSeeder(AdminProperties properties, UserAccounts accounts, PasswordEncoder encoder, Validator validator) {
        this.properties = properties;
        this.accounts = accounts;
        this.encoder = encoder;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    Outcome seed() {
        boolean hasEmail = !isBlank(properties.email());
        boolean hasPassword = !isBlank(properties.password());
        if (!hasEmail && !hasPassword) {
            log.info("ADMIN_EMAIL/ADMIN_PASSWORD not set: no admin account seeded");
            return Outcome.SKIPPED;
        }
        if (hasEmail != hasPassword) {
            throw new IllegalStateException("ADMIN_EMAIL and ADMIN_PASSWORD must both be set or both be empty");
        }
        var credentials = new AdminCredentials(EmailAddresses.normalize(properties.email()), properties.password());
        Set<ConstraintViolation<AdminCredentials>> violations = validator.validate(credentials);
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Invalid ADMIN_EMAIL/ADMIN_PASSWORD: " + describe(violations));
        }
        boolean created = accounts.createWithPassword(credentials.email(), encoder.encode(credentials.password()), Role.ADMIN)
                .isPresent();
        if (!created) {
            log.info("Admin account {} already exists: left unchanged", credentials.email());
            return Outcome.ALREADY_PRESENT;
        }
        log.info("Admin account {} created", credentials.email());
        return Outcome.CREATED;
    }

    /** Field names and messages only: never the rejected values, which include the password. */
    private static String describe(Set<ConstraintViolation<AdminCredentials>> violations) {
        return violations.stream()
                .sorted(Comparator.comparing(v -> v.getPropertyPath().toString()))
                .map(v -> v.getPropertyPath() + " " + v.getMessage())
                .collect(Collectors.joining("; "));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
