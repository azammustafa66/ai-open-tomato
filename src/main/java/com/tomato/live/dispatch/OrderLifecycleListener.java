package com.tomato.live.dispatch;

import com.tomato.live.order.OrderReady;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.OrderStatusChanged;
import com.tomato.live.rider.RiderCapacity;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Keeps dispatch in step with order status, synchronously inside the order's own transaction: a READY order is
 * queued; a DELIVERED order frees its rider's slot; a cancelled order closes its offers, frees every slot they
 * held and leaves the queue. The order module never calls dispatch.
 */
@Component
class OrderLifecycleListener {

    private final DispatchJobs jobs;
    private final Offers offers;
    private final RiderCapacity capacity;

    OrderLifecycleListener(DispatchJobs jobs, Offers offers, RiderCapacity capacity) {
        this.jobs = jobs;
        this.offers = offers;
        this.capacity = capacity;
    }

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
