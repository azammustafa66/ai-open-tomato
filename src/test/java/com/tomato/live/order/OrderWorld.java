package com.tomato.live.order;

import com.tomato.live.auth.JwtService;
import com.tomato.live.auth.Role;
import com.tomato.live.auth.UserAccounts;
import com.tomato.live.common.GeoPoint;
import com.tomato.live.restaurant.RestaurantDirectory;
import com.tomato.live.rider.RiderRegistry;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Real actors (database rows plus a bearer token) and orders inserted straight into any state, so the
 * order ITs can set up a scenario without walking the whole lifecycle through the API.
 */
final class OrderWorld {

    static final long SEEDED_TOTAL_CENTS = 1_000;

    /** {@code id} is the id the API uses for this actor: users.id for customers/admins, else the row id. */
    record Actor(Role role, UUID id, String bearer) {}

    private final JdbcClient jdbc;
    private final UserAccounts users;
    private final RestaurantDirectory restaurants;
    private final RiderRegistry riders;
    private final JwtService jwt;

    OrderWorld(JdbcClient jdbc, UserAccounts users, RestaurantDirectory restaurants, RiderRegistry riders, JwtService jwt) {
        this.jdbc = jdbc;
        this.users = users;
        this.restaurants = restaurants;
        this.riders = riders;
        this.jwt = jwt;
    }

    Actor customer() {
        UUID userId = users.createTokenOnly(Role.CUSTOMER);
        return actor(Role.CUSTOMER, userId, userId);
    }

    Actor restaurant() {
        UUID userId = users.createTokenOnly(Role.RESTAURANT);
        UUID restaurantId = restaurants.register(userId, "Test Kitchen", new GeoPoint(12.97, 77.59));
        return actor(Role.RESTAURANT, userId, restaurantId);
    }

    Actor rider() {
        UUID userId = users.createTokenOnly(Role.RIDER);
        return actor(Role.RIDER, userId, riders.register(userId, 3));
    }

    Actor admin() {
        UUID userId = users.createTokenOnly(Role.ADMIN);
        return actor(Role.ADMIN, userId, userId);
    }

    private Actor actor(Role role, UUID userId, UUID actorId) {
        return new Actor(role, actorId, "Bearer " + jwt.issue(userId, role, actorId));
    }

    /** An order already in {@code status}; {@code rider} may be null (not assigned). */
    UUID insertOrder(Actor customer, Actor restaurant, Actor rider, OrderStatus status, String paymentStatus) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO orders (id, customer_id, restaurant_id, status, payment_status, total_cents, rider_id)
                VALUES (:id, :customer, :restaurant, :status, :payment, :total, :rider)""")
                .param("id", id)
                .param("customer", customer.id())
                .param("restaurant", restaurant.id())
                .param("status", status.name())
                .param("payment", paymentStatus)
                .param("total", SEEDED_TOTAL_CENTS)
                .param("rider", rider == null ? null : rider.id())
                .update();
        return id;
    }

    String statusOf(UUID orderId) {
        return jdbc.sql("SELECT status FROM orders WHERE id = :id").param("id", orderId).query(String.class).single();
    }

    int versionOf(UUID orderId) {
        return jdbc.sql("SELECT version FROM orders WHERE id = :id").param("id", orderId).query(Integer.class).single();
    }

    void markPaid(UUID orderId) {
        jdbc.sql("UPDATE orders SET payment_status = 'PAID' WHERE id = :id").param("id", orderId).update();
    }

    int eventCount(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM order_events WHERE order_id = :id")
                .param("id", orderId)
                .query(Integer.class)
                .single();
    }
}
