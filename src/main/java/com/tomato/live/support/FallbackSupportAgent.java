package com.tomato.live.support;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The rules path: keyword intent (decided by the caller), the same tools, and fixed templates. */
@Component
@RequiredArgsConstructor
class FallbackSupportAgent {

    private final AnswerTemplates templates;

    SupportAnswer answer(Intent intent, SupportTools tools) {
        SupportFacts facts = tools.facts();
        return new SupportAnswer(templates.answer(intent, facts), intent, facts, SupportAnswer.RULES);
    }
}
