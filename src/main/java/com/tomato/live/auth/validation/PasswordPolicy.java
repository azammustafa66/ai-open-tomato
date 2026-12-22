package com.tomato.live.auth.validation;

import java.nio.charset.StandardCharsets;

/** Register and admin-seed password rule: 12+ characters, at most 72 UTF-8 bytes (BCrypt's limit), a letter and a digit. */
final class PasswordPolicy {

    static final int MIN_LENGTH = 12;
    static final int MAX_BYTES = 72;

    private PasswordPolicy() {}

    static boolean isStrong(String password) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return false;
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return false;
        }

        return password.codePoints().anyMatch(Character::isLetter)
                && password.codePoints().anyMatch(Character::isDigit);
    }
}
