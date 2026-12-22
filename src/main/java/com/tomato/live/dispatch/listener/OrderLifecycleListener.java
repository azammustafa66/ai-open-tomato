package com.tomato.live.dispatch.listener;

import com.tomato.live.dispatch.repository.DispatchJobs;
import com.tomato.live.dispatch.repository.Offers;
import com.tomato.live.order.event.OrderReady;
import com.tomato.live.order.event.OrderStatusChanged;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.rider.service.RiderCapacity;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Keeps dispatch in step with order status, synchronously inside the order's own transaction: a READY order is
 * queued; a DELIVERED order frees its rider's slot; a cancelled order closes its offers, frees every slot they
 * held and leaves the queue. The order module never calls dispatch.
 */
@Component
@RequiredArgsConstructor
class OrderLifecycleListener {

    private final DispatchJobs jobs;
    private final Offers offers;
    private final RiderCapacity capacity;

    @EventListener
    void onReady(OrderReady event) {
        jobs.enqueueDispatch(event.orderId());
    }

    /** Runs after the order row is updated, so it holds the order lock first, like every other offer flow. */
    @EventListener
    void onStatusChanged(OrderStatusChanged event) {
        if (event.to() == OrderStatus.DELIVERED) {
            offers.acceptedRider(event.orderId()).ifPresent(capacity::release);
        } else if (event.to() == OrderStatus.CANCELLED) {
            offers.cancelOpen(event.orderId()).forEach(capacity::release);
            jobs.deleteAllFor(event.orderId());
        }
    }
}
