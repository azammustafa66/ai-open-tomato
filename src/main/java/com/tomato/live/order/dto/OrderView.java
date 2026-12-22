package com.tomato.live.order.dto;

import com.tomato.live.common.model.LatLng;
import com.tomato.live.common.model.Money;
import com.tomato.live.order.model.OrderRecord;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The order as every endpoint returns it. Amounts in currency units; {@code rider_id} null until assigned. */
public record OrderView(
        UUID id,
        OrderStatus status,
        PaymentStatus paymentStatus,
        BigDecimal total,
        UUID customerId,
        UUID restaurantId,
        UUID riderId,
        List<ItemView> items,
        LatLng delivery,
        Instant createdAt,
        Instant updatedAt) {

    record ItemView(String name, int quantity, BigDecimal price) {
    }

    public static OrderView of(OrderRecord order) {
        return new OrderView(
                order.id(),
                order.status(),
                order.paymentStatus(),
                Money.fromCents(order.totalCents()),
                order.customerId(),
                order.restaurantId(),
                order.riderId(),
                order.items().stream()
                        .map(i -> new ItemView(i.name(), i.quantity(), Money.fromCents(i.priceCents())))
                        .toList(),
                order.delivery() == null ? null : new LatLng(order.delivery().lat(), order.delivery().lng()),
                order.createdAt(),
                order.updatedAt());
    }
}
