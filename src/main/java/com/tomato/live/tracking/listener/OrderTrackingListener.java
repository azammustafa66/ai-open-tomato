package com.tomato.live.tracking.listener;

import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.event.OrderStatusChanged;
import com.tomato.live.order.event.RiderAssigned;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderTracking;
import com.tomato.live.tracking.repository.TrackingStore.Publication;
import com.tomato.live.tracking.repository.TrackingStore;
import com.tomato.live.tracking.service.EtaCalculator;
import com.tomato.live.tracking.stream.TrackingEvents.Envelope;
import com.tomato.live.tracking.stream.TrackingEvents.StatusEvent;
import com.tomato.live.tracking.stream.TrackingEvents;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

/**
 * Order changes into Redis, after commit only (a rollback pushes nothing): keeps the rider's active set and the
 * track hash up to date and publishes a {@code status} event on {@code order:{id}}. A failure is logged, never
 * thrown: the change is already committed and the caller must still get its answer.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class OrderTrackingListener {

    private final OrderTracking orders;
    private final TrackingStore store;
    private final ObjectMapper json;

    @TransactionalEventListener
    void onAssigned(RiderAssigned event) {
        try {
            Optional<TrackedOrder> order = orders.find(event.orderId());
            order.filter(o -> o.restaurant() != null && !EtaCalculator.isFinished(o.status()))
                    .ifPresent(o -> store.track(withRider(o, event.riderId())));
            publish(event.orderId(), OrderStatus.READY, OrderStatus.READY, event.riderId(), event.at());
        } catch (RuntimeException e) {
            log.warn("Tracking update for assignment of order {} failed", event.orderId(), e);
        }
    }

    @TransactionalEventListener
    void onStatusChanged(OrderStatusChanged event) {
        try {
            Optional<TrackedOrder> order = orders.find(event.orderId());
            UUID riderId = order.map(TrackedOrder::riderId).orElse(null);
            if (EtaCalculator.isFinished(event.to()) && riderId != null) {
                store.untrack(event.orderId(), riderId);
            } else if (event.to() == OrderStatus.PICKED_UP) {
                order.filter(o -> o.status() == OrderStatus.PICKED_UP && o.riderId() != null
                        && o.restaurant() != null).ifPresent(store::track);
            }
            publish(event.orderId(), event.to(), event.from(), riderId, event.at());
        } catch (RuntimeException e) {
            log.warn("Tracking update for order {} ({} -> {}) failed", event.orderId(), event.from(), event.to(), e);
        }
    }

    private void publish(UUID orderId, OrderStatus to, OrderStatus from, UUID riderId, Instant at) {
        StatusEvent status = new StatusEvent(orderId, to, from, riderId, at);
        store.publish(new Publication(orderId, json.writeValueAsString(new Envelope(TrackingEvents.STATUS, status))));
    }

    private static TrackedOrder withRider(TrackedOrder order, UUID riderId) {
        return new TrackedOrder(order.id(), order.customerId(), riderId, order.status(), order.restaurant(),
                order.delivery());
    }
}
