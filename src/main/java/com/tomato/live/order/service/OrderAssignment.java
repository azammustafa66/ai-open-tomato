package com.tomato.live.order.service;

import com.tomato.live.order.event.RiderAssigned;
import com.tomato.live.order.model.OrderRecord;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.repository.OrderRepository;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order module's API for dispatch: the only way another module puts a rider on an order. Joins the
 * caller's transaction, so the assignment, its RIDER_ASSIGNED event and the caller's offer change commit
 * together. A successful assignment publishes {@link RiderAssigned} in that transaction.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class OrderAssignment {

    public static final String RIDER_ASSIGNED_EVENT = "RIDER_ASSIGNED";

    private final OrderRepository orders;
    private final ApplicationEventPublisher events;
    private final Clock clock;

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
