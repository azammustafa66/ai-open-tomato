package com.tomato.live.order.dto;

import com.tomato.live.order.model.OrderStatus;
import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/**
 * One row of an order's {@code order_events}: {@code type} is CREATED, STATUS_CHANGED, PAYMENT or RIDER_ASSIGNED.
 * {@code from} and {@code to} are set for status changes only; {@code actorRole} may be null (system events).
 */
@NamedInterface("api")
public record TimelineEvent(String type, OrderStatus from, OrderStatus to, String actorRole, Instant at) {}
