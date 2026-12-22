package com.tomato.live.order;

import java.time.Instant;

/**
 * One row of an order's {@code order_events}: {@code type} is CREATED, STATUS_CHANGED, PAYMENT or RIDER_ASSIGNED.
 * {@code from} and {@code to} are set for status changes only; {@code actorRole} may be null (system events).
 */
public record TimelineEvent(String type, OrderStatus from, OrderStatus to, String actorRole, Instant at) {}
