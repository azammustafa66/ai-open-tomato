package com.tomato.live.support.service;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.model.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.service.OrderTracking;
import com.tomato.live.support.agent.FallbackSupportAgent;
import com.tomato.live.support.agent.GeminiSupportAgent;
import com.tomato.live.support.agent.GroundingCheck;
import com.tomato.live.support.agent.SupportTools;
import com.tomato.live.support.agent.SupportToolsFactory;
import com.tomato.live.support.dto.AskRequest;
import com.tomato.live.support.dto.SupportAnswer;
import com.tomato.live.support.dto.SupportFacts;
import com.tomato.live.support.model.Intent;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers a support question about one order. Only the order's customer or an admin may ask; anyone else gets
 * the same 404 as an unknown order. Gemini answers when configured; the rules answer when it is not, when it
 * fails or is too slow, and when its answer claims a status the tools did not return. Deliberately not
 * transactional: the model call never holds a database transaction open.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SupportService {

    private final OrderTracking orders;
    private final SupportToolsFactory tools;
    private final IntentClassifier intents;
    private final FallbackSupportAgent fallback;
    private final GroundingCheck grounding;
    private final GeminiSupportAgent gemini;

    public SupportAnswer ask(CurrentActor actor, AskRequest request) {
        TrackedOrder order = orders.find(request.orderId())
                .filter(found -> maySee(actor, found))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No such order"));
        SupportTools orderTools = tools.forOrder(order);
        Intent intent = intents.classify(request.question());
        return askModel(gemini, request.question(), intent, orderTools)
                .orElseGet(() -> fallback.answer(intent, orderTools));
    }

    private Optional<SupportAnswer> askModel(GeminiSupportAgent agent, String question, Intent intent,
            SupportTools orderTools) {
        try {
            String text = agent.answer(question, orderTools);
            SupportFacts facts = orderTools.facts();
            if (!grounding.isGrounded(text, facts.status())) {
                log.warn("Model answer claimed {} for a {} order; using the rules answer",
                        grounding.mentioned(text), facts.status());
                return Optional.empty();
            }
            return Optional.of(new SupportAnswer(text, intent, facts, SupportAnswer.GEMINI));
        } catch (RuntimeException e) {
            log.warn("Model answer failed; using the rules answer: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean maySee(CurrentActor actor, TrackedOrder order) {
        return actor.role() == Role.ADMIN
                || (actor.role() == Role.CUSTOMER && order.customerId().equals(actor.actorId()));
    }
}
