package com.tomato.live.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A restaurant at a random spot with a customer 2 km away, orders inserted in any state, and the support and
 * order endpoints called through MockMvc.
 */
final class SupportWorld {

    /** HTTP status and parsed body of one call. */
    record Reply(int status, JsonNode body) {}

    static final double DELIVERY_METERS = 2_000;

    final OrderWorld orders;
    final JdbcClient jdbc;
    final GeoPoint center;
    final GeoPoint delivery;
    final Actor customer;
    final Actor restaurant;
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final RiderLocationStore locations;

    private SupportWorld(ApplicationContext context, MockMvc mvc) {
        this.jdbc = context.getBean(JdbcClient.class);
        this.orders = new OrderWorld(jdbc, context.getBean(UserAccounts.class),
                context.getBean(RestaurantDirectory.class), context.getBean(RiderRegistry.class),
                context.getBean(JwtService.class));
        this.mvc = mvc;
        this.json = context.getBean(ObjectMapper.class);
        this.locations = context.getBean(RiderLocationStore.class);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        this.center = new GeoPoint(random.nextDouble(-60, 60), random.nextDouble(-170, 170));
        this.delivery = center.destination(0, DELIVERY_METERS);
        this.customer = orders.customer();
        this.restaurant = orders.restaurantAt(center);
    }

    static SupportWorld create(ApplicationContext context, MockMvc mvc) {
        return new SupportWorld(context, mvc);
    }

    /**
     * A paid order of {@link #customer} in {@code status}; {@code rider} may be null. A rider is placed 1 km south
     * of the restaurant, so a live order has an ETA.
     */
    UUID order(OrderStatus status, Actor rider) {
        if (rider != null) {
            locations.recordAll(List.of(new RiderPosition(rider.id(), center.destination(180, 1_000))),
                    Instant.now());
        }
        return orders.insertOrder(customer, restaurant, rider, status, "PAID", delivery);
    }

    /** An order in {@code status} with a rider when the status needs one (READY gets none). */
    UUID orderIn(OrderStatus status) {
        boolean needsRider = status == OrderStatus.PICKED_UP || status == OrderStatus.DELIVERED;
        return order(status, needsRider ? orders.rider() : null);
    }

    void unpay(UUID orderId) {
        jdbc.sql("UPDATE orders SET payment_status = 'PENDING' WHERE id = :id").param("id", orderId).update();
    }

    /** Moves the order's creation (and readiness, when set) {@code by} into the past. */
    void age(UUID orderId, Duration by) {
        jdbc.sql("""
                UPDATE orders SET created_at = created_at - make_interval(secs => :secs),
                                  ready_at = ready_at - make_interval(secs => :secs)
                WHERE id = :id""")
                .param("secs", by.toSeconds())
                .param("id", orderId)
                .update();
    }

    void readySince(UUID orderId, Duration ago) {
        jdbc.sql("UPDATE orders SET ready_at = now() - make_interval(secs => :secs) WHERE id = :id")
                .param("secs", ago.toSeconds())
                .param("id", orderId)
                .update();
    }

    String delayReasonOf(UUID orderId) {
        return jdbc.sql("SELECT delay_reason FROM orders WHERE id = :id").param("id", orderId)
                .query(String.class).optional().orElse(null);
    }

    Reply ask(Actor actor, UUID orderId, String question) throws Exception {
        String body = json.writeValueAsString(java.util.Map.of("order_id", orderId.toString(), "question", question));
        return askRaw(actor == null ? null : actor.bearer(), body);
    }

    Reply askRaw(String bearer, String body) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/support/ask")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return send(bearer, request);
    }

    Reply getOrder(Actor actor, UUID orderId) throws Exception {
        return send(actor.bearer(), get("/api/orders/{id}", orderId));
    }

    Reply delays(Actor actor) throws Exception {
        return send(actor == null ? null : actor.bearer(), get("/api/ops/delays"));
    }

    private Reply send(String bearer, MockHttpServletRequestBuilder request) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString();
        return new Reply(response.getStatus(), content.isEmpty() ? null : json.readTree(content));
    }
}
