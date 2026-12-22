package com.tomato.live.order.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;


import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class IdempotencyKeyTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t"})
    void missingOrBlankKeyIsRequired(String raw) {
        ApiException error = catchThrowableOfType(ApiException.class, () -> IdempotencyKey.parse(raw));

        assertThat(error.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.code()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"key\u0000x", "café", "line\nbreak", "tab\tinside"})
    void keyOutsidePrintableAsciiIsAValidationError(String raw) {
        assertValidationError(raw);
    }

    @Test
    void keyLongerThan255CharactersIsAValidationError() {
        assertValidationError("k".repeat(256));
    }

    @Test
    void keyOf255PrintableCharactersIsAccepted() {
        String raw = "k".repeat(255);

        assertThat(IdempotencyKey.parse(raw).value()).isEqualTo(raw);
    }

    @Test
    void typicalUuidKeyIsAcceptedAsIs() {
        assertThat(IdempotencyKey.parse("8e0f3c1a-6f2b-4d0e-9a51-2c7d8b9e0f11").value())
                .isEqualTo("8e0f3c1a-6f2b-4d0e-9a51-2c7d8b9e0f11");
    }

    private static void assertValidationError(String raw) {
        ApiException error = catchThrowableOfType(ApiException.class, () -> IdempotencyKey.parse(raw));

        assertThat(error.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.errors()).extracting(FieldViolation::field).containsExactly("Idempotency-Key");
    }
}
