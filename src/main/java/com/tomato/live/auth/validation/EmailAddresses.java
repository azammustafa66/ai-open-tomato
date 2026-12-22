package com.tomato.live.auth.validation;

import java.util.Locale;

/** Emails are stored and compared trimmed and lower-cased, so login and uniqueness ignore case. */
public final class EmailAddresses {

    private EmailAddresses() {}

    public static String normalize(String raw) {
        return raw == null ? null : raw.strip().toLowerCase(Locale.ROOT);
    }
}
