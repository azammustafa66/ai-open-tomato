package com.tomato.live.support.service;

import com.tomato.live.support.config.SupportProperties;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every {@code tomato.support.sweep-interval}, reclassifies up to {@code sweep-batch} active orders, so
 * GET /api/ops/delays is current without anyone asking. One order failing does not stop the sweep.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DelaySweeper {

    private final com.tomato.live.order.service.OrderTimeline orders;
    private final OrderDelays delays;
    private final SupportProperties properties;

    @Scheduled(fixedDelayString = "${tomato.support.sweep-interval:30s}",
            initialDelayString = "${tomato.support.sweep-interval:30s}")
    void scheduledSweep() {
        if (properties.sweepEnabled()) {
            sweep();
        }
    }

    /** Returns how many orders were classified. */
    public int sweep() {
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
