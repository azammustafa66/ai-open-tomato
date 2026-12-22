package com.tomato.live.order;

import com.tomato.live.restaurant.RestaurantDirectory;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The order module's read API for live tracking: one order with its route. No access check here. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OrderTracking {

    private final OrderRepository orders;
    private final RestaurantDirectory restaurants;

    @Transactional(readOnly = true)
    public Optional<TrackedOrder> find(UUID orderId) {
        return orders.find(orderId).map(order -> new TrackedOrder(order.id(), order.customerId(), order.riderId(),
                order.status(), restaurants.location(order.restaurantId()).orElse(null), order.delivery()));
    }
}
