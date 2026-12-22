package com.tomato.live.order;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order module's API for dispatch: the only way another module puts a rider on an order. Joins the
 * caller's transaction, so the assignment, its RIDER_ASSIGNED event and the caller's offer change commit
 * together. A successful assignment publishes {@link RiderAssigned} in that transaction.
 */
@Service
public class OrderAssignment {

    static final String RIDER_ASSIGNED_EVENT = "RIDER_ASSIGNED";

    private final OrderRepository orders;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    OrderAssignment(OrderRepository orders, ApplicationEventPublisher events, Clock clock) {
        this.orders = orders;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Compare-and-set: sets the rider only while the order is READY with no rider. True when it matched, and
     * then a RIDER_ASSIGNED event is recorded; false leaves the order unchanged.
     */
    @Transactional
    public boolean assign(UUID orderId, UUID riderId) {
        if (orders.assignRider(orderId, riderId) != 1) {
            return false;
        }
        orders.insertRiderAssignedEvent(orderId, riderId);
        events.publishEvent(new RiderAssigned(orderId, riderId, clock.instant()));
        return true;
    }

    /** The order's restaurant, while the order still wants a rider (READY, none assigned). */
    @Transactional(readOnly = true)
    public Optional<UUID> dispatchableRestaurant(UUID orderId) {
        return orders.find(orderId)
                .filter(order -> order.status() == OrderStatus.READY && order.riderId() == null)
                .map(OrderRecord::restaurantId);
    }
}
