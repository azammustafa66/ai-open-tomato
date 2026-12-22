package com.tomato.live.support;

import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.dto.TimelineEvent;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.support.config.SupportProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Default support properties and hand-built order facts for the support unit tests. */
public final class SupportFixtures {

    public static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    private SupportFixtures() {}

    public static SupportProperties properties() {
        return new SupportProperties(Duration.ofMinutes(5), Duration.ofMinutes(20), Duration.ofMinutes(2),
                Duration.ofSeconds(60), Duration.ofSeconds(30), true, 500, 500,
                new SupportProperties.Gemini(Duration.ofSeconds(8)));
    }

    /** An order created {@code age} ago in {@code status}; no rider, no events. */
    public static OrderFacts order(OrderStatus status, PaymentStatus payment, Duration age) {
        return new OrderFacts(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, status, payment,
                NOW.minus(age), null, null, null, List.of());
    }

    public static OrderFacts withRider(OrderFacts order, Instant assignedAt) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), UUID.randomUUID(),
                order.status(), order.paymentStatus(), order.createdAt(), order.readyAt(), assignedAt,
                order.delayReason(), order.timeline());
    }

    public static OrderFacts withReadyAt(OrderFacts order, Instant readyAt) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), order.riderId(),
                order.status(), order.paymentStatus(), order.createdAt(), readyAt, order.assignedAt(),
                order.delayReason(), order.timeline());
    }

    public static OrderFacts withEvents(OrderFacts order, TimelineEvent... events) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), order.riderId(),
                order.status(), order.paymentStatus(), order.createdAt(), order.readyAt(), order.assignedAt(),
                order.delayReason(), List.of(events));
    }

    public static TimelineEvent moved(OrderStatus from, OrderStatus to, Instant at) {
        return new TimelineEvent("STATUS_CHANGED", from, to, "RESTAURANT", at);
    }

    public static Instant ago(Duration duration) {
        return NOW.minus(duration);
    }
}
