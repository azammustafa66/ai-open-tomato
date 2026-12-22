package com.tomato.live.order;

import java.time.Instant;
import java.util.UUID;

/** Published inside the READY transaction; dispatch enqueues the order for assignment in that same transaction. */
public record OrderReady(UUID orderId, UUID restaurantId, Instant readyAt) {
}
