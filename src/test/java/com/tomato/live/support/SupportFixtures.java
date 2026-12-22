package com.tomato.live.support;

import com.tomato.live.order.OrderFacts;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.order.TimelineEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Default support properties and hand-built order facts for the support unit tests. */
final class SupportFixtures {

    static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    private SupportFixtures() {}

    static SupportProperties properties() {
        return new SupportProperties(Duration.ofMinutes(5), Duration.ofMinutes(20), Duration.ofMinutes(2),
                Duration.ofSeconds(60), Duration.ofSeconds(30), true, 500, 500,
                new SupportProperties.Gemini("", "gemini-3.5-flash-lite", Duration.ofSeconds(8)));
    }

    /** An order created {@code age} ago in {@code status}; no rider, no events. */
    static OrderFacts order(OrderStatus status, PaymentStatus payment, Duration age) {
        return new OrderFacts(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, status, payment,
                NOW.minus(age), null, null, null, List.of());
    }

    static OrderFacts withRider(OrderFacts order, Instant assignedAt) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), UUID.randomUUID(),
                order.status(), order.paymentStatus(), order.createdAt(), order.readyAt(), assignedAt,
                order.delayReason(), order.timeline());
    }

    static OrderFacts withReadyAt(OrderFacts order, Instant readyAt) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), order.riderId(),
                order.status(), order.paymentStatus(), order.createdAt(), readyAt, order.assignedAt(),
                order.delayReason(), order.timeline());
    }

    static OrderFacts withEvents(OrderFacts order, TimelineEvent... events) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), order.riderId(),
                order.status(), order.paymentStatus(), order.createdAt(), order.readyAt(), order.assignedAt(),
                order.delayReason(), List.of(events));
    }

    static TimelineEvent moved(OrderStatus from, OrderStatus to, Instant at) {
        return new TimelineEvent("STATUS_CHANGED", from, to, "RESTAURANT", at);
    }

    static Instant ago(Duration duration) {
        return NOW.minus(duration);
    }
}
