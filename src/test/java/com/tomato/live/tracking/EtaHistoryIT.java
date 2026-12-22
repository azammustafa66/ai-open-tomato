package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderTracking;
import com.tomato.live.tracking.service.OrderEta;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/** Every ping's ETA is kept, newest five, in Redis, so support can see an ETA that keeps growing. */
@TrackingIntegrationTest
class EtaHistoryIT {

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired OrderEta etas;
    @Autowired OrderTracking orders;

    private TrackingWorld world;
    private Actor rider;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        world = TrackingWorld.create(context, mvc);
        orderId = world.readyOrder();
        rider = world.orders.rider();
        world.assign(orderId, rider);
    }

    private GeoPoint south(double meters) {
        return world.center.destination(180, meters);
    }

    @Test
    void eachPingAddsItsEtaOldestFirst() throws Exception {
        world.ping(rider, south(500));
        world.ping(rider, south(1_000));
        world.ping(rider, south(1_500));

        List<Long> samples = etas.recentEtaSeconds(orderId);

        assertThat(samples).hasSize(3);
        assertThat(samples).isSortedAccordingTo(Long::compare);
        assertThat(samples.get(2)).isGreaterThan(samples.get(0));
        double meters = south(1_500).distanceMeters(world.center) + world.center.distanceMeters(world.delivery);
        assertThat(samples.get(2)).isEqualTo(TrackingWorld.etaFor(meters));
    }

    @Test
    void onlyTheNewestFiveAreKept() throws Exception {
        for (int i = 1; i <= 7; i++) {
            world.ping(rider, south(i * 200));
        }

        List<Long> samples = etas.recentEtaSeconds(orderId);

        assertThat(samples).hasSize(5);
        double third = south(600).distanceMeters(world.center) + world.center.distanceMeters(world.delivery);
        assertThat(samples.get(0)).isEqualTo(TrackingWorld.etaFor(third));
    }

    @Test
    void theHistoryIsDroppedWhenTheOrderFinishes() throws Exception {
        world.ping(rider, south(500));
        world.move(rider, orderId, OrderStatus.PICKED_UP);
        world.ping(rider, world.center);
        world.move(rider, orderId, OrderStatus.DELIVERED);

        await().atMost(Duration.ofSeconds(5)).until(() -> etas.recentEtaSeconds(orderId).isEmpty());
    }

    @Test
    void theCurrentEtaMatchesTheLatestPing() throws Exception {
        world.ping(rider, south(1_000));

        long now = etas.etaSeconds(orders.find(orderId).orElseThrow()).orElseThrow();

        // Redis GEO stores the position as a geohash, so a read-back estimate may differ by a second.
        assertThat(etas.recentEtaSeconds(orderId)).singleElement()
                .satisfies(sample -> assertThat(sample).isCloseTo(now, org.assertj.core.data.Offset.offset(2L)));
    }

    @Test
    void anOrderWithNoPingsHasNoHistoryAndNoEstimateYet() {
        assertThat(etas.recentEtaSeconds(UUID.randomUUID())).isEmpty();
        assertThat(etas.recentEtaSeconds(orderId)).isEmpty();
        assertThat(etas.etaSeconds(orders.find(orderId).orElseThrow())).isEmpty();
    }
}
