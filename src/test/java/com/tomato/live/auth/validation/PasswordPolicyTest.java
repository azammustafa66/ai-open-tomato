package com.tomato.live.auth.validation;

import static org.assertj.core.api.Assertions.assertThat;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PasswordPolicyTest {

    @Test
    void twelveCharactersWithLetterAndDigitIsStrong() {
        assertThat(PasswordPolicy.isStrong("abcdefghijk1")).isTrue();
    }

    @Test
    void elevenCharactersIsTooShort() {
        assertThat(PasswordPolicy.isStrong("abcdefghij1")).isFalse();
    }

    @Test
    void exactlySeventyTwoBytesIsAccepted() {
        assertThat(PasswordPolicy.isStrong("a1" + "x".repeat(70))).isTrue();
    }

    @Test
    void seventyThreeBytesIsTooLongForBcrypt() {
        assertThat(PasswordPolicy.isStrong("a1" + "x".repeat(71))).isFalse();
    }

    @Test
    void multiByteCharactersCountAsBytesNotCharacters() {
        // 37 characters but 1 + 36 * 2 = 73 UTF-8 bytes.
        assertThat(PasswordPolicy.isStrong("1" + "é".repeat(36))).isFalse();
        assertThat(PasswordPolicy.isStrong("1" + "é".repeat(35))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-digits-in-this-one", "123456789012345", "!!!!!!!!!!!!!!!!"})
    void missingLetterOrDigitIsWeak(String password) {
        assertThat(PasswordPolicy.isStrong(password)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void nullOrEmptyIsWeak(String password) {
        assertThat(PasswordPolicy.isStrong(password)).isFalse();
    }
}
