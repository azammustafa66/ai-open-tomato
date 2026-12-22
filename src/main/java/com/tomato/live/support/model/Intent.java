package com.tomato.live.support.model;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** What a support question is about. Serialized as {@code where}, {@code why_late} or {@code other}. */
public enum Intent {
    WHERE,
    WHY_LATE,
    OTHER;

    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
