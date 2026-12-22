package com.tomato.live.order;

import com.tomato.live.common.GeoPoint;
import java.util.UUID;

/**
 * What live tracking needs to know about an order. {@code riderId} is null until a rider is assigned;
 * {@code delivery} is null for a pickup order with no delivery point.
 */
public record TrackedOrder(UUID id, UUID customerId, UUID riderId, OrderStatus status, GeoPoint restaurant,
        GeoPoint delivery) {}
