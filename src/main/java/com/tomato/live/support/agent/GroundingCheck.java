package com.tomato.live.support.agent;

import com.tomato.live.order.model.OrderStatus;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Which order statuses an answer claims, by the phrases a person would use for each. An answer is grounded
 * when it claims no status other than the one the tools returned.
 */
@Component
public class GroundingCheck {

    private static final Map<OrderStatus, Pattern> PHRASES = Map.of(
            OrderStatus.PLACED, phrases("placed"),
            OrderStatus.ACCEPTED, phrases("accepted|being prepared|preparing"),
            OrderStatus.READY, phrases("ready"),
            OrderStatus.PICKED_UP, phrases("picked up|picked_up|on the way|on its way|out for delivery"),
            OrderStatus.DELIVERED, phrases("delivered"),
            OrderStatus.CANCELLED, phrases("cancelled|canceled"));

    public Set<OrderStatus> mentioned(String answer) {
        Set<OrderStatus> found = EnumSet.noneOf(OrderStatus.class);
        PHRASES.forEach((status, pattern) -> {
            if (pattern.matcher(answer).find()) {
                found.add(status);
            }
        });
        return Set.copyOf(found);
    }

    public boolean isGrounded(String answer, OrderStatus status) {
        return Set.of(status).containsAll(mentioned(answer));
    }

    private static Pattern phrases(String alternatives) {
        return Pattern.compile("\\b(" + alternatives + ")\\b", Pattern.CASE_INSENSITIVE);
    }
}
