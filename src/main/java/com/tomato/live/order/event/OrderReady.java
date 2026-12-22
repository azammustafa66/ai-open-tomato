package com.tomato.live.order.event;

import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Published inside the READY transaction; dispatch enqueues the order for assignment in that same transaction. */
@NamedInterface("api")
public record OrderReady(UUID orderId, UUID restaurantId, Instant readyAt) {
}
