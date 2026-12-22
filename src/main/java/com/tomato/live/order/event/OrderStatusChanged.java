package com.tomato.live.order.event;

import com.tomato.live.order.model.OrderStatus;
import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Published inside the transaction of every successful status change. */
@NamedInterface("api")
public record OrderStatusChanged(UUID orderId, OrderStatus from, OrderStatus to, Instant at) {
}
