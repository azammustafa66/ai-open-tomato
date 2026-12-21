package com.tomato.live.auth;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Creates rows in {@code users}. Phase 2 adds email/password accounts; this phase only needs token-only ones. */
@Service
public class UserAccounts {

    private final JdbcClient jdbc;

    UserAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A user with no email or password: it can only act through a token issued for it. */
    public UUID createTokenOnly(Role role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO users (id, role) VALUES (:id, :role)")
                .param("id", id)
                .param("role", role.name())
                .update();
        return id;
    }
}
