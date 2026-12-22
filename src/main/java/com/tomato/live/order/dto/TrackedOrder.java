package com.tomato.live.order.dto;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.model.OrderStatus;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * What live tracking needs to know about an order. {@code riderId} is null until a rider is assigned;
 * {@code delivery} is null for a pickup order with no delivery point.
 */
@NamedInterface("api")
public record TrackedOrder(UUID id, UUID customerId, UUID riderId, OrderStatus status, GeoPoint restaurant,
        GeoPoint delivery) {}
