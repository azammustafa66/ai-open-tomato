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
public final class OrderWorld {

    public static final long SEEDED_TOTAL_CENTS = 1_000;

    /** {@code id} is the id the API uses for this actor: users.id for customers/admins, else the row id. */
    public record Actor(Role role, UUID id, String bearer) {}

    private final JdbcClient jdbc;
    private final UserAccounts users;
    private final RestaurantDirectory restaurants;
    private final RiderRegistry riders;
    private final JwtService jwt;

    public OrderWorld(JdbcClient jdbc, UserAccounts users, RestaurantDirectory restaurants, RiderRegistry riders, JwtService jwt) {
        this.jdbc = jdbc;
        this.users = users;
        this.restaurants = restaurants;
        this.riders = riders;
        this.jwt = jwt;
    }

    public Actor customer() {
        UUID userId = users.createTokenOnly(Role.CUSTOMER);
        return actor(Role.CUSTOMER, userId, userId);
    }

    public Actor restaurant() {
        return restaurantAt(new GeoPoint(12.97, 77.59));
    }

    public Actor restaurantAt(GeoPoint location) {
        UUID userId = users.createTokenOnly(Role.RESTAURANT);
        UUID restaurantId = restaurants.register(userId, "Test Kitchen", location);
        return actor(Role.RESTAURANT, userId, restaurantId);
    }

    public Actor rider() {
        return rider(3);
    }

    public Actor rider(int capacity) {
        UUID userId = users.createTokenOnly(Role.RIDER);
        return actor(Role.RIDER, userId, riders.register(userId, capacity));
    }

    public Actor admin() {
        UUID userId = users.createTokenOnly(Role.ADMIN);
        return actor(Role.ADMIN, userId, userId);
    }

    private Actor actor(Role role, UUID userId, UUID actorId) {
        return new Actor(role, actorId, "Bearer " + jwt.issue(userId, role, actorId));
    }

    /** An order already in {@code status}; {@code rider} may be null (not assigned). */
    public UUID insertOrder(Actor customer, Actor restaurant, Actor rider, OrderStatus status, String paymentStatus) {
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

    /** Like {@link #insertOrder(Actor, Actor, Actor, OrderStatus, String)}, with a delivery point (may be null). */
    public UUID insertOrder(Actor customer, Actor restaurant, Actor rider, OrderStatus status, String paymentStatus,
            GeoPoint delivery) {
        UUID id = insertOrder(customer, restaurant, rider, status, paymentStatus);
        if (delivery != null) {
            jdbc.sql("UPDATE orders SET delivery_lat = :lat, delivery_lng = :lng WHERE id = :id")
                    .param("lat", delivery.lat())
                    .param("lng", delivery.lng())
                    .param("id", id)
                    .update();
        }
        return id;
    }

    public String statusOf(UUID orderId) {
        return jdbc.sql("SELECT status FROM orders WHERE id = :id").param("id", orderId).query(String.class).single();
    }

    public int versionOf(UUID orderId) {
        return jdbc.sql("SELECT version FROM orders WHERE id = :id").param("id", orderId).query(Integer.class).single();
    }

    public void markPaid(UUID orderId) {
        jdbc.sql("UPDATE orders SET payment_status = 'PAID' WHERE id = :id").param("id", orderId).update();
    }

    public int eventCount(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM order_events WHERE order_id = :id")
                .param("id", orderId)
                .query(Integer.class)
                .single();
    }
}
