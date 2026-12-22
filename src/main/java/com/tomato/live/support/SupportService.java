package com.tomato.live.support;

import com.tomato.live.auth.CurrentActor;
import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.OrderTracking;
import com.tomato.live.order.TrackedOrder;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers a support question about one order. Only the order's customer or an admin may ask; anyone else gets
 * the same 404 as an unknown order. Gemini answers when configured; the rules answer when it is not, when it
 * fails or is too slow, and when its answer claims a status the tools did not return. Deliberately not
 * transactional: the model call never holds a database transaction open.
 */
@Service
class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    private final OrderTracking orders;
    private final SupportToolsFactory tools;
    private final IntentClassifier intents;
    private final FallbackSupportAgent fallback;
    private final GroundingCheck grounding;
    private final Optional<GeminiSupportAgent> gemini;

    SupportService(OrderTracking orders, SupportToolsFactory tools, IntentClassifier intents,
            FallbackSupportAgent fallback, GroundingCheck grounding, Optional<GeminiSupportAgent> gemini) {
        this.orders = orders;
        this.tools = tools;
        this.intents = intents;
        this.fallback = fallback;
        this.grounding = grounding;
        this.gemini = gemini;
    }

    SupportAnswer ask(CurrentActor actor, AskRequest request) {
        TrackedOrder order = orders.find(request.orderId())
                .filter(found -> maySee(actor, found))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No such order"));
        SupportTools orderTools = tools.forOrder(order);
        Intent intent = intents.classify(request.question());
        return gemini.flatMap(agent -> askModel(agent, request.question(), intent, orderTools))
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
