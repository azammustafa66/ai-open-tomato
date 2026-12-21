package com.tomato.live.order;

import java.time.Instant;
import java.util.UUID;

/** Published inside the transaction of every successful status change. */
public record OrderStatusChanged(UUID orderId, OrderStatus from, OrderStatus to, Instant at) {
}
