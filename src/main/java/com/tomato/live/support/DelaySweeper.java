package com.tomato.live.support;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every {@code tomato.support.sweep-interval}, reclassifies up to {@code sweep-batch} active orders, so
 * GET /api/ops/delays is current without anyone asking. One order failing does not stop the sweep.
 */
@Component
class DelaySweeper {

    private static final Logger log = LoggerFactory.getLogger(DelaySweeper.class);

    private final com.tomato.live.order.OrderTimeline orders;
    private final OrderDelays delays;
    private final SupportProperties properties;

    DelaySweeper(com.tomato.live.order.OrderTimeline orders, OrderDelays delays, SupportProperties properties) {
        this.orders = orders;
        this.delays = delays;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${tomato.support.sweep-interval:30s}",
            initialDelayString = "${tomato.support.sweep-interval:30s}")
    void scheduledSweep() {
        if (properties.sweepEnabled()) {
            sweep();
        }
    }

    /** Returns how many orders were classified. */
    int sweep() {
        int done = 0;
        try {
            for (UUID orderId : orders.activeOrderIds(properties.sweepBatch())) {
                done += refresh(orderId) ? 1 : 0;
            }
        } catch (RuntimeException e) {
            log.warn("Delay sweep failed after {} orders", done, e);
        }
        return done;
    }

    private boolean refresh(UUID orderId) {
        try {
            delays.refresh(orderId);
            return true;
        } catch (RuntimeException e) {
            log.warn("Delay classification of order {} failed", orderId, e);
            return false;
        }
    }
}
