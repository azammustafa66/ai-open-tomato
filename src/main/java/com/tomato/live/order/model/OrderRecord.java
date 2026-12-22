package com.tomato.live.order.model;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.common.model.GeoPoint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One order as stored, with its items. */
public record OrderRecord(
        UUID id,
        UUID customerId,
        UUID restaurantId,
        UUID riderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        long totalCents,
        GeoPoint delivery,
        Instant readyAt,
        Instant createdAt,
        Instant updatedAt,
        List<NewOrder.Item> items) {

    public OrderRecord {
        items = List.copyOf(items);
    }

    public OrderRecord withItems(List<NewOrder.Item> newItems) {
        return new OrderRecord(id, customerId, restaurantId, riderId, status, paymentStatus, totalCents, delivery,
                readyAt, createdAt, updatedAt, newItems);
    }

    /** Admins see every order; anyone else only orders they are a party to. */
    public boolean visibleTo(CurrentActor actor) {
        UUID me = actor.actorId();
        return switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> customerId.equals(me);
            case RESTAURANT -> restaurantId.equals(me);
            case RIDER -> me.equals(riderId);
        };
    }
}
