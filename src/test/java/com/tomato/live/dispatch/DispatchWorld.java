package com.tomato.live.dispatch;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.order.model.OrderStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * One dispatch scenario: a restaurant at a random centre (far from every other test's riders in the shared
 * Redis), riders placed some meters north of it, and orders moved to READY through the API so the real
 * OrderReady listener enqueues them. Time is moved by rewriting expires_at / run_at in SQL, never by sleeping.
 */
final class DispatchWorld {

    private final OrderWorld world;
    private final JdbcClient jdbc;
    private final RiderLocationStore locations;
    private final Clock clock;
    private final MockMvc mvc;

    final GeoPoint center = randomCenter();
    final Actor customer;
    final Actor restaurant;
    final Actor admin;

    DispatchWorld(OrderWorld world, JdbcClient jdbc, RiderLocationStore locations, Clock clock, MockMvc mvc) {
        this.world = world;
        this.jdbc = jdbc;
        this.locations = locations;
        this.clock = clock;
        this.mvc = mvc;
        this.customer = world.customer();
        this.restaurant = world.restaurantAt(center);
        this.admin = world.admin();
    }

    /** A centre away from the poles and the antimeridian, so a few km around it never wraps. */
    static GeoPoint randomCenter() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return new GeoPoint(random.nextDouble(-60, 60), random.nextDouble(-170, 170));
    }

    Actor onlineRider(double metersNorth) {
        return onlineRider(metersNorth, 3);
    }

    Actor onlineRider(double metersNorth, int capacity) {
        Actor rider = world.rider(capacity);
        seen(rider, metersNorth, Duration.ZERO);
        return rider;
    }

    /** Records the rider's position, last seen {@code ago} before now. */
    void seen(Actor rider, double metersNorth, Duration ago) {
        locations.recordAll(List.of(new RiderPosition(rider.id(), center.destination(0, metersNorth))),
                clock.instant().minus(ago));
    }

    /** A paid order taken to READY by its restaurant through the API. */
    UUID readyOrder() throws Exception {
        UUID id = world.insertOrder(customer, restaurant, null, OrderStatus.ACCEPTED, "PAID");
        move(restaurant, id, "READY").andExpect(status().isOk());
        return id;
    }

    ResultActions move(Actor actor, UUID orderId, String to) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", orderId)
                .header(HttpHeaders.AUTHORIZATION, actor.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"" + to + "\"}"));
    }

    ResultActions accept(Actor rider, UUID offerId) throws Exception {
        return mvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", rider.id(), offerId)
                .header(HttpHeaders.AUTHORIZATION, rider.bearer()));
    }

    int acceptStatus(Actor rider, UUID offerId) throws Exception {
        return accept(rider, offerId).andReturn().getResponse().getStatus();
    }

    ResultActions offers(Actor rider) throws Exception {
        return mvc.perform(get("/api/riders/{id}/offers", rider.id()).header(HttpHeaders.AUTHORIZATION, rider.bearer()));
    }

    Optional<UUID> pendingOffer(UUID orderId) {
        return jdbc.sql("SELECT id FROM offers WHERE order_id = :id AND state = 'PENDING'")
                .param("id", orderId).query(UUID.class).optional();
    }

    UUID pendingOfferOrFail(UUID orderId) {
        return pendingOffer(orderId).orElseThrow(() -> new AssertionError("no pending offer for " + orderId));
    }

    UUID offerRider(UUID offerId) {
        return jdbc.sql("SELECT rider_id FROM offers WHERE id = :id").param("id", offerId).query(UUID.class).single();
    }

    String offerState(UUID offerId) {
        return jdbc.sql("SELECT state FROM offers WHERE id = :id").param("id", offerId).query(String.class).single();
    }

    int load(Actor rider) {
        return jdbc.sql("SELECT load FROM riders WHERE id = :id").param("id", rider.id()).query(Integer.class).single();
    }

    void fill(Actor rider) {
        jdbc.sql("UPDATE riders SET load = capacity WHERE id = :id").param("id", rider.id()).update();
    }

    UUID riderOf(UUID orderId) {
        return jdbc.sql("SELECT rider_id FROM orders WHERE id = :id").param("id", orderId).query(UUID.class).optional()
                .orElse(null);
    }

    String statusOf(UUID orderId) {
        return world.statusOf(orderId);
    }

    int jobs(UUID orderId, String kind) {
        return jdbc.sql("SELECT count(*) FROM dispatch_jobs WHERE order_id = :id AND kind = :kind")
                .param("id", orderId).param("kind", kind).query(Integer.class).single();
    }

    /** True when the order's DISPATCH job waits for a later run and is not leased. */
    boolean dispatchRescheduled(UUID orderId) {
        return jdbc.sql("""
                SELECT run_at > now() AND locked_until IS NULL FROM dispatch_jobs
                WHERE order_id = :id AND kind = 'DISPATCH'""")
                .param("id", orderId).query(Boolean.class).single();
    }

    /** Makes every job of the order due now (as if the backoff had passed). */
    void dueNow(UUID orderId) {
        jdbc.sql("UPDATE dispatch_jobs SET run_at = now() - interval '1 second', locked_until = NULL WHERE order_id = :id")
                .param("id", orderId).update();
    }

    /** The offer's TTL has passed: expires_at moves into the past, and its timeout job falls due. */
    void expire(UUID offerId) {
        jdbc.sql("UPDATE offers SET expires_at = now() - interval '1 second' WHERE id = :id").param("id", offerId).update();
        jdbc.sql("UPDATE dispatch_jobs SET run_at = now() - interval '1 second' WHERE offer_id = :id")
                .param("id", offerId).update();
    }

    int riderAssignedEvents(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM order_events WHERE order_id = :id AND type = 'RIDER_ASSIGNED'")
                .param("id", orderId).query(Integer.class).single();
    }
}
