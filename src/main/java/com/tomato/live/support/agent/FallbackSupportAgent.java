package com.tomato.live.support.agent;

import com.tomato.live.support.dto.SupportAnswer;
import com.tomato.live.support.dto.SupportFacts;
import com.tomato.live.support.model.Intent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The rules path: keyword intent (decided by the caller), the same tools, and fixed templates. */
@Component
@RequiredArgsConstructor
public class FallbackSupportAgent {

    private final AnswerTemplates templates;

    public SupportAnswer answer(Intent intent, SupportTools tools) {
        SupportFacts facts = tools.facts();
        return new SupportAnswer(templates.answer(intent, facts), intent, facts, SupportAnswer.RULES);
    }
}
