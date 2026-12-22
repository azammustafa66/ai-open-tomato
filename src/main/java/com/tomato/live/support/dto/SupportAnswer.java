package com.tomato.live.support.dto;

import com.tomato.live.support.model.Intent;

/** The response of {@code POST /api/support/ask}. {@code source} is {@code gemini} or {@code rules}. */
public record SupportAnswer(String answer, Intent intent, SupportFacts facts, String source) {

    public static final String GEMINI = "gemini";
    public static final String RULES = "rules";
}
