package com.tomato.live.order.service;

import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The order module's read API for live tracking: one order with its route. No access check here. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class OrderTracking {

    private final OrderRepository orders;
    private final RestaurantDirectory restaurants;

    @Transactional(readOnly = true)
    public Optional<TrackedOrder> find(UUID orderId) {
        return orders.find(orderId).map(order -> new TrackedOrder(order.id(), order.customerId(), order.riderId(),
                order.status(), restaurants.location(order.restaurantId()).orElse(null), order.delivery()));
    }
}
