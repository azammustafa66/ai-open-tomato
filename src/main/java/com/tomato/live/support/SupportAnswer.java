package com.tomato.live.support;

/** The response of {@code POST /api/support/ask}. {@code source} is {@code gemini} or {@code rules}. */
public record SupportAnswer(String answer, Intent intent, SupportFacts facts, String source) {

    static final String GEMINI = "gemini";
    static final String RULES = "rules";
}
