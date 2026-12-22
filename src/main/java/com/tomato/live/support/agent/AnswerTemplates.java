package com.tomato.live.support.agent;

import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.dto.SupportFacts;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.support.model.Intent;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The rules fallback's answers. Each status sentence names its own status and no other; the delay and ETA
 * sentences name none, so a templated answer is always grounded.
 */
@Component
public class AnswerTemplates {

    private static final long SECONDS_PER_MINUTE = 60;

    private static final Map<OrderStatus, String> STATUS = Map.of(
            OrderStatus.PLACED, "Your order has been placed, but the restaurant hasn't confirmed it yet.",
            OrderStatus.ACCEPTED, "The restaurant has accepted your order and is preparing it.",
            OrderStatus.READY, "Your order is ready and waiting for its rider to collect it.",
            OrderStatus.PICKED_UP, "Your rider has picked up your order and it's on the way.",
            OrderStatus.DELIVERED, "Your order has been delivered.",
            OrderStatus.CANCELLED, "Your order was cancelled.");

    private static final Map<DelayReason, String> REASON = Map.of(
            DelayReason.ON_TIME, "Nothing is holding it up: it is on schedule.",
            DelayReason.PAYMENT_PENDING, "We are still waiting for your payment to be confirmed.",
            DelayReason.KITCHEN_DELAY, "The kitchen is taking longer than usual.",
            DelayReason.NO_RIDER_AVAILABLE, "We are having trouble finding a free rider nearby.",
            DelayReason.RIDER_DELAYED, "Your rider is taking longer than expected.");

    private static final String HELP = "I can help with where your order is and why it might be late.";

    public String answer(Intent intent, SupportFacts facts) {
        String status = STATUS.get(facts.status());
        if (isFinished(facts.status())) {
            return intent == Intent.OTHER ? join(status, HELP) : status;
        }
        return switch (intent) {
            case WHERE -> join(status, arrival(facts.etaSeconds()));
            case WHY_LATE -> join(status, REASON.get(facts.delayReason()), arrival(facts.etaSeconds()));
            case OTHER -> join(status, HELP);
        };
    }

    private static String arrival(Long etaSeconds) {
        if (etaSeconds == null) {
            return "";
        }
        long minutes = Math.max(1, Math.ceilDiv(etaSeconds, SECONDS_PER_MINUTE));
        return "Estimated arrival in about " + minutes + (minutes == 1 ? " minute." : " minutes.");
    }

    private static boolean isFinished(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    private static String join(String... sentences) {
        return String.join(" ", java.util.Arrays.stream(sentences).filter(s -> !s.isEmpty()).toList());
    }
}
