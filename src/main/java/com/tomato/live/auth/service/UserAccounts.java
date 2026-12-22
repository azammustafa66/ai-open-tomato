package com.tomato.live.auth.service;

import com.tomato.live.auth.model.Role;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** Rows in {@code users}: token-only actors (eval hook) and email/password accounts. Emails arrive normalised. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class UserAccounts {

    private final JdbcClient jdbc;

    /** A user with no email or password: it can only act through a token issued for it. */
    public UUID createTokenOnly(Role role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO users (id, role) VALUES (:id, :role)")
                .param("id", id)
                .param("role", role.name())
                .update();
        return id;
    }

    /** Email and BCrypt hash of an account that can log in. */
    record StoredCredentials(UUID id, String passwordHash, Role role) {}

    /** Inserts an email/password account; empty when the email is already taken. */
    Optional<UUID> createWithPassword(String email, String passwordHash, Role role) {
        UUID id = UUID.randomUUID();
        int rows = jdbc.sql("""
                INSERT INTO users (id, email, password_hash, role) VALUES (:id, :email, :hash, :role)
                ON CONFLICT (email) DO NOTHING""")
                .param("id", id)
                .param("email", email)
                .param("hash", passwordHash)
                .param("role", role.name())
                .update();
        return rows == 1 ? Optional.of(id) : Optional.empty();
    }

    /** The account for a login attempt; accounts without a password (token-only) are not returned. */
    Optional<StoredCredentials> findCredentials(String email) {
        return jdbc.sql("SELECT id, password_hash, role FROM users WHERE email = :email AND password_hash IS NOT NULL")
                .param("email", email)
                .query((rs, n) -> new StoredCredentials(
                        rs.getObject("id", UUID.class), rs.getString("password_hash"), Role.valueOf(rs.getString("role"))))
                .optional();
    }
}
