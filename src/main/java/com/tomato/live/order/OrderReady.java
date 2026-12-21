package com.tomato.live.order;

import java.time.Instant;
import java.util.UUID;

/** Published inside the READY transaction; dispatch (Phase 5) enqueues the order for assignment. */
public record OrderReady(UUID orderId, UUID restaurantId, Instant readyAt) {
}
