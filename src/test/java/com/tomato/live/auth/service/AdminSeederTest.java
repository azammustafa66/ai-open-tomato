package com.tomato.live.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;


import com.tomato.live.auth.config.AdminProperties;
import com.tomato.live.auth.model.Role;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class AdminSeederTest {

    private static final String PASSWORD = "admin-passw0rd-long";
    private static final int FAST_BCRYPT_STRENGTH = 4;

    private static ValidatorFactory factory;
    private static Validator validator;

    private final UserAccounts accounts = mock(UserAccounts.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(FAST_BCRYPT_STRENGTH);

    @BeforeAll
    static void startValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private AdminSeeder seeder(String email, String password) {
        return new AdminSeeder(new AdminProperties(email, password), accounts, encoder, validator);
    }

    @Test
    void skipsWhenNeitherValueIsSet() {
        assertThat(seeder(null, null).seed()).isEqualTo(AdminSeeder.Outcome.SKIPPED);
        assertThat(seeder("", "  ").seed()).isEqualTo(AdminSeeder.Outcome.SKIPPED);
        verify(accounts, never()).createWithPassword(anyString(), anyString(), any());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
            "admin@example.com, NULL",
            "NULL, " + PASSWORD,
            "not-an-email, " + PASSWORD,
            "admin@example.com, short1",
            "admin@example.com, no-digits-at-all-here"})
    void failsStartupOnPartialOrInvalidConfiguration(String email, String password) {
        assertThatThrownBy(() -> seeder(email, password).seed())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_");
        verify(accounts, never()).createWithPassword(anyString(), anyString(), any());
    }

    @Test
    void createsAdminWithNormalisedEmailAndBcryptHash() {
        when(accounts.createWithPassword(anyString(), anyString(), eq(Role.ADMIN)))
                .thenReturn(Optional.of(UUID.randomUUID()));

        assertThat(seeder("  Admin@Example.COM ", PASSWORD).seed()).isEqualTo(AdminSeeder.Outcome.CREATED);

        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(accounts).createWithPassword(eq("admin@example.com"), hash.capture(), eq(Role.ADMIN));
        assertThat(encoder.matches(PASSWORD, hash.getValue())).isTrue();
    }

    @Test
    void leavesAnExistingAccountUnchanged() {
        when(accounts.createWithPassword(anyString(), anyString(), eq(Role.ADMIN))).thenReturn(Optional.empty());

        assertThat(seeder("admin@example.com", PASSWORD).seed()).isEqualTo(AdminSeeder.Outcome.ALREADY_PRESENT);
    }
}
