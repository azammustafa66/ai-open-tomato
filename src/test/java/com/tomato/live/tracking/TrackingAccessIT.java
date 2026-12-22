package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.OrderWorld.Actor;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

@TrackingIntegrationTest
class TrackingAccessIT {

    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;

    private TrackingWorld world;
    private UUID orderId;
    private Actor rider;

    @BeforeEach
    void setUp() {
        world = TrackingWorld.create(context, mvc);
        orderId = world.readyOrder();
        rider = world.orders.rider();
        world.assign(orderId, rider);
    }

    private void assertStreams(Actor actor) {
        try (SseClient stream = SseClient.open(port, orderId, actor.bearer())) {
            assertThat(stream.status()).isEqualTo(200);
            assertThat(stream.contentType()).startsWith("text/event-stream");
            assertThat(stream.expect("snapshot").get("order_id").asString()).isEqualTo(orderId.toString());
        }
    }

    private void assertNotFound(UUID id, Actor actor) {
        try (SseClient stream = SseClient.open(port, id, actor.bearer())) {
            assertThat(stream.status()).isEqualTo(404);
            assertThat(stream.contentType()).startsWith("application/problem+json");
            JsonNode body = stream.errorBody();
            assertThat(body.get("code").asString()).isEqualTo("ORDER_NOT_FOUND");
            assertThat(body.get("status").asInt()).isEqualTo(404);
        }
    }

    @Test
    void theOrdersCustomerCanTrackIt() {
        assertStreams(world.customer);
    }

    @Test
    void anAdminCanTrackAnyOrder() {
        assertStreams(world.orders.admin());
    }

    @Test
    void anotherCustomerGetsTheSame404AsAMissingOrder() {
        assertNotFound(orderId, world.orders.customer());
    }

    @Test
    void theRestaurantGets404() {
        assertNotFound(orderId, world.restaurant);
    }

    @Test
    void theAssignedRiderAndOtherRidersGet404() {
        assertNotFound(orderId, rider);
        assertNotFound(orderId, world.orders.rider());
    }

    @Test
    void anUnknownOrderGets404() {
        assertNotFound(UUID.randomUUID(), world.customer);
    }

    @Test
    void noTokenGets401() {
        try (SseClient stream = SseClient.open(port, orderId, null)) {
            assertThat(stream.status()).isEqualTo(401);
            assertThat(stream.errorBody().get("code").asString()).isEqualTo("UNAUTHORIZED");
        }
    }
}
