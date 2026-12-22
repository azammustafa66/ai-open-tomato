package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderAssignment;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A restaurant at a random spot, a customer 3 km north of it, and helpers that drive the order the way the real
 * system does: assignment through {@link OrderAssignment}, status moves and pings through the API.
 */
final class TrackingWorld {

    static final double DELIVERY_METERS = 3_000;
    private static final double METERS_PER_SECOND = 20_000.0 / 3_600.0;
    private static final long BUFFER_SECONDS = 60;
    private static final long NO_RIDER_SECONDS = 600;

    final OrderWorld orders;
    final GeoPoint center;
    final GeoPoint delivery;
    final Actor customer;
    final Actor restaurant;
    private final MockMvc mvc;
    private final OrderAssignment assignment;

    private TrackingWorld(OrderWorld orders, MockMvc mvc, OrderAssignment assignment) {
        this.orders = orders;
        this.mvc = mvc;
        this.assignment = assignment;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        this.center = new GeoPoint(random.nextDouble(-60, 60), random.nextDouble(-170, 170));
        this.delivery = center.destination(0, DELIVERY_METERS);
        this.customer = orders.customer();
        this.restaurant = orders.restaurantAt(center);
    }

    static TrackingWorld create(ApplicationContext context, MockMvc mvc) {
        OrderWorld orders = new OrderWorld(context.getBean(JdbcClient.class), context.getBean(UserAccounts.class),
                context.getBean(RestaurantDirectory.class), context.getBean(RiderRegistry.class),
                context.getBean(JwtService.class));
        return new TrackingWorld(orders, mvc, context.getBean(OrderAssignment.class));
    }

    /** A paid READY order with no rider, delivering to {@link #delivery}. */
    UUID readyOrder() {
        return orders.insertOrder(customer, restaurant, null, OrderStatus.READY, "PAID", delivery);
    }

    UUID orderIn(OrderStatus status, GeoPoint deliveryPoint) {
        return orders.insertOrder(customer, restaurant, null, status, "PAID", deliveryPoint);
    }

    void assign(UUID orderId, Actor rider) {
        assertThat(assignment.assign(orderId, rider.id())).isTrue();
    }

    void move(Actor actor, UUID orderId, OrderStatus to) throws Exception {
        int status = mvc.perform(post("/api/orders/{id}/status", orderId)
                        .header(HttpHeaders.AUTHORIZATION, actor.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"" + to.name() + "\"}"))
                .andReturn().getResponse().getStatus();
        assertThat(status).as("move to %s", to).isEqualTo(200);
    }

    void ping(Actor rider, GeoPoint at) throws Exception {
        int status = mvc.perform(post("/api/riders/{id}/location", rider.id())
                        .header(HttpHeaders.AUTHORIZATION, rider.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format(Locale.ROOT, "{\"lat\": %s, \"lng\": %s}", at.lat(), at.lng())))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(204);
    }

    /** The ETA rule at the default 20 km/h for {@code meters} of riding. */
    static long etaFor(double meters) {
        return (long) Math.ceil(meters / METERS_PER_SECOND + BUFFER_SECONDS);
    }

    /** No rider yet: ten minutes plus the restaurant-to-customer ride plus the buffer. */
    long etaWithoutRider() {
        return (long) Math.ceil(NO_RIDER_SECONDS + center.distanceMeters(delivery) / METERS_PER_SECOND
                + BUFFER_SECONDS);
    }
}
