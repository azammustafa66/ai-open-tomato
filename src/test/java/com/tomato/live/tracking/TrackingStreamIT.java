package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.event.OrderStatusChanged;
import com.tomato.live.order.event.RiderAssigned;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.tracking.repository.TrackingStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@TrackingIntegrationTest
class TrackingStreamIT {

    private static final double GEO_PRECISION = 1e-5;

    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired RiderLocationStore locations;
    @Autowired ApplicationEventPublisher events;
    @Autowired TransactionTemplate transactions;

    private TrackingWorld world;

    @BeforeEach
    void setUp() {
        world = TrackingWorld.create(context, mvc);
    }

    private SseClient open(UUID orderId) {
        SseClient client = SseClient.open(port, orderId, world.customer.bearer());
        assertThat(client.status()).isEqualTo(200);
        return client;
    }

    @Test
    void snapshotThenAssignmentPickupLocationsAndDeliveryThenTheStreamEnds() throws Exception {
        UUID orderId = world.readyOrder();
        Actor rider = world.orders.rider();
        GeoPoint start = world.center.destination(180, 1_000);
        world.ping(rider, start);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("order_id").asString()).isEqualTo(orderId.toString());
            assertThat(snapshot.get("status").asString()).isEqualTo("READY");
            assertThat(snapshot.get("rider_id").isNull()).isTrue();
            assertThat(snapshot.get("rider").isNull()).isTrue();
            assertThat(snapshot.get("eta_seconds").asLong()).isEqualTo(world.etaWithoutRider());
            assertThat(Instant.parse(snapshot.get("at").asString())).isNotNull();

            world.assign(orderId, rider);
            JsonNode assigned = stream.expect("status");
            assertThat(assigned.get("status").asString()).isEqualTo("READY");
            assertThat(assigned.get("previous_status").asString()).isEqualTo("READY");
            assertThat(assigned.get("rider_id").asString()).isEqualTo(rider.id().toString());

            world.ping(rider, start);
            JsonNode toRestaurant = stream.expect("location");
            assertThat(toRestaurant.get("rider_id").asString()).isEqualTo(rider.id().toString());
            assertThat(toRestaurant.get("lat").asDouble()).isEqualTo(start.lat());
            assertThat(toRestaurant.get("lng").asDouble()).isEqualTo(start.lng());
            assertThat(toRestaurant.get("eta_seconds").asLong()).isEqualTo(TrackingWorld.etaFor(
                    start.distanceMeters(world.center) + world.center.distanceMeters(world.delivery)));

            world.move(rider, orderId, OrderStatus.PICKED_UP);
            JsonNode pickedUp = stream.expect("status");
            assertThat(pickedUp.get("status").asString()).isEqualTo("PICKED_UP");
            assertThat(pickedUp.get("previous_status").asString()).isEqualTo("READY");
            assertThat(pickedUp.get("rider_id").asString()).isEqualTo(rider.id().toString());

            GeoPoint halfway = world.center.destination(0, 1_500);
            GeoPoint nearly = world.center.destination(0, 2_800);
            world.ping(rider, halfway);
            long first = stream.expect("location").get("eta_seconds").asLong();
            world.ping(rider, nearly);
            long second = stream.expect("location").get("eta_seconds").asLong();
            assertThat(first).isEqualTo(TrackingWorld.etaFor(halfway.distanceMeters(world.delivery)));
            assertThat(second).isEqualTo(TrackingWorld.etaFor(nearly.distanceMeters(world.delivery)))
                    .isLessThan(first);

            world.move(rider, orderId, OrderStatus.DELIVERED);
            JsonNode delivered = stream.expect("status");
            assertThat(delivered.get("status").asString()).isEqualTo("DELIVERED");
            assertThat(delivered.get("previous_status").asString()).isEqualTo("PICKED_UP");
            stream.assertEnds();
        }
    }

    @Test
    void theSnapshotCarriesTheAssignedRidersPositionAndEta() {
        UUID orderId = world.readyOrder();
        Actor rider = world.orders.rider();
        GeoPoint at = world.center.destination(90, 500);
        locations.recordAll(List.of(new RiderPosition(rider.id(), at)), Instant.now());
        world.assign(orderId, rider);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("rider_id").asString()).isEqualTo(rider.id().toString());
            assertThat(snapshot.get("rider").get("lat").asDouble()).isCloseTo(at.lat(), within(GEO_PRECISION));
            assertThat(snapshot.get("rider").get("lng").asDouble()).isCloseTo(at.lng(), within(GEO_PRECISION));
            assertThat(snapshot.get("eta_seconds").asLong()).isCloseTo(TrackingWorld.etaFor(
                    at.distanceMeters(world.center) + world.center.distanceMeters(world.delivery)),
                    within(1L));
        }
    }

    @Test
    void anAssignedRiderWithNoKnownPositionHasANullPositionAndEta() {
        UUID orderId = world.readyOrder();
        Actor rider = world.orders.rider();
        world.assign(orderId, rider);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("rider_id").asString()).isEqualTo(rider.id().toString());
            assertThat(snapshot.get("rider").isNull()).isTrue();
            assertThat(snapshot.get("eta_seconds").isNull()).isTrue();
        }
    }

    @Test
    void aPickupOrderWithNoDeliveryPointHasANullEta() {
        UUID orderId = world.orderIn(OrderStatus.ACCEPTED, null);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("status").asString()).isEqualTo("ACCEPTED");
            assertThat(snapshot.get("eta_seconds").isNull()).isTrue();
        }
    }

    @Test
    void aCancelledOrderEndsTheStream() throws Exception {
        UUID orderId = world.readyOrder();

        try (SseClient stream = open(orderId)) {
            stream.expect("snapshot");
            world.move(world.orders.admin(), orderId, OrderStatus.CANCELLED);

            JsonNode cancelled = stream.expect("status");
            assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(cancelled.get("previous_status").asString()).isEqualTo("READY");
            stream.assertEnds();
        }
    }

    @Test
    void anOrderAlreadyFinishedGetsItsSnapshotThenTheStreamEnds() {
        UUID orderId = world.orderIn(OrderStatus.DELIVERED, world.delivery);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("status").asString()).isEqualTo("DELIVERED");
            assertThat(snapshot.get("eta_seconds").isNull()).isTrue();
            stream.assertEnds();
        }
    }

    @Test
    void aFinishedOrderNeverRevealsItsFormerRidersCurrentPosition() {
        Actor rider = world.orders.rider();
        locations.recordAll(List.of(new RiderPosition(rider.id(), world.center.destination(0, 300))), Instant.now());
        UUID orderId = world.orders.insertOrder(world.customer, world.restaurant, rider, OrderStatus.DELIVERED,
                "PAID", world.delivery);

        try (SseClient stream = open(orderId)) {
            JsonNode snapshot = stream.expect("snapshot");
            assertThat(snapshot.get("rider_id").asString()).isEqualTo(rider.id().toString());
            assertThat(snapshot.get("rider").isNull()).isTrue();
            stream.assertEnds();
        }
    }

    @Test
    void aRolledBackChangePushesNothing() throws Exception {
        UUID orderId = world.readyOrder();
        Actor rider = world.orders.rider();

        try (SseClient stream = open(orderId)) {
            stream.expect("snapshot");
            transactions.executeWithoutResult(tx -> {
                events.publishEvent(new RiderAssigned(orderId, rider.id(), Instant.now()));
                events.publishEvent(new OrderStatusChanged(orderId, OrderStatus.READY, OrderStatus.PICKED_UP,
                        Instant.now()));
                tx.setRollbackOnly();
            });
            assertThat(stream.eventsWithin(Duration.ofMillis(700))).isEmpty();

            world.move(world.orders.admin(), orderId, OrderStatus.CANCELLED);
            JsonNode next = stream.expect("status");
            assertThat(next.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(next.get("rider_id").isNull()).isTrue();
        }
        assertThat(redis.opsForSet().isMember(TrackingStore.activeOrdersKey(rider.id()), orderId.toString()))
                .isFalse();
    }

    @Test
    void aMessagePublishedByAnotherInstanceReachesThisInstancesEmitter() {
        UUID orderId = world.readyOrder();

        try (SseClient stream = open(orderId)) {
            stream.expect("snapshot");
            redis.convertAndSend("order:" + orderId, """
                    {"event":"location","data":{"order_id":"%s","rider_id":"%s","lat":1.5,"lng":2.5,\
                    "eta_seconds":123,"at":"2026-12-22T10:00:00Z"}}""".formatted(orderId, UUID.randomUUID()));

            JsonNode location = stream.expect("location");
            assertThat(location.get("eta_seconds").asLong()).isEqualTo(123);
            assertThat(location.get("lat").asDouble()).isEqualTo(1.5);
        }
    }

    @Test
    void everySubscriberOfTheOrderGetsTheEvent() throws Exception {
        UUID orderId = world.readyOrder();
        Actor admin = world.orders.admin();

        try (SseClient first = open(orderId); SseClient second = SseClient.open(port, orderId, admin.bearer())) {
            first.expect("snapshot");
            second.expect("snapshot");
            world.move(admin, orderId, OrderStatus.CANCELLED);

            assertThat(first.expect("status").get("status").asString()).isEqualTo("CANCELLED");
            assertThat(second.expect("status").get("status").asString()).isEqualTo("CANCELLED");
        }
    }
}
