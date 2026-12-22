package com.tomato.live.order.dto;

import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * An order as support and the delay classifier see it: its row plus its timeline, oldest event first.
 * {@code riderId}, {@code readyAt}, {@code assignedAt} and {@code delayReason} may be null.
 */
@NamedInterface("api")
public record OrderFacts(
        UUID id,
        UUID customerId,
        UUID restaurantId,
        UUID riderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        Instant createdAt,
        Instant readyAt,
        Instant assignedAt,
        String delayReason,
        List<TimelineEvent> timeline) {

    public OrderFacts {
        timeline = List.copyOf(timeline);
    }
}
