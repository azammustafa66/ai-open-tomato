package com.tomato.live.order.service;

import com.tomato.live.order.dto.LateOrder;
import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.dto.TimelineEvent;
import com.tomato.live.order.repository.OrderTimelineQueries;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order module's API for support: an order with its timeline, the active orders to classify, and the
 * stored delay reason. No access check here. Writing a delay reason never bumps the order's version: it is a
 * label, not a state change.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class OrderTimeline {

    private final OrderTimelineQueries queries;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Optional<OrderFacts> find(UUID orderId) {
        return queries.order(orderId).map(order -> withTimeline(order, queries.events(orderId)));
    }

    /** Undelivered, uncancelled orders, oldest first. */
    @Transactional(readOnly = true)
    public List<UUID> activeOrderIds(int limit) {
        return queries.activeOrderIds(limit);
    }

    /** True when the stored reason changed; a finished order or an unchanged reason is left alone. */
    @Transactional
    public boolean recordDelayReason(UUID orderId, String reason) {
        return queries.recordDelayReason(orderId, reason, clock.instant()) == 1;
    }

    /** Active orders whose reason is not ON_TIME, longest classified first. */
    @Transactional(readOnly = true)
    public List<LateOrder> lateOrders(int limit) {
        return queries.lateOrders(limit);
    }

    private static OrderFacts withTimeline(OrderFacts order, List<TimelineEvent> timeline) {
        return new OrderFacts(order.id(), order.customerId(), order.restaurantId(), order.riderId(), order.status(),
                order.paymentStatus(), order.createdAt(), order.readyAt(), order.assignedAt(), order.delayReason(),
                timeline);
    }
}
