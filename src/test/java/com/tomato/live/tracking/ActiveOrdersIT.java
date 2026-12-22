package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.tracking.repository.TrackingStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.test.web.servlet.MockMvc;

@TrackingIntegrationTest
class ActiveOrdersIT {

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisMessageListenerContainer container;

    private TrackingWorld world;
    private Actor rider;

    @BeforeEach
    void setUp() {
        world = TrackingWorld.create(context, mvc);
        rider = world.orders.rider();
    }

    private boolean isActive(UUID orderId) {
        return Boolean.TRUE.equals(redis.opsForSet()
                .isMember(TrackingStore.activeOrdersKey(rider.id()), orderId.toString()));
    }

    private Map<Object, Object> track(UUID orderId) {
        return redis.opsForHash().entries(TrackingStore.trackKey(orderId));
    }

    @Test
    void assigningAddsTheOrderToTheRidersActiveSetWithItsRoute() {
        UUID orderId = world.readyOrder();

        world.assign(orderId, rider);

        assertThat(isActive(orderId)).isTrue();
        assertThat(track(orderId))
                .containsEntry("rider_id", rider.id().toString())
                .containsEntry("status", "READY")
                .containsEntry("restaurant_lat", Double.toString(world.center.lat()))
                .containsEntry("restaurant_lng", Double.toString(world.center.lng()))
                .containsEntry("delivery_lat", Double.toString(world.delivery.lat()))
                .containsEntry("delivery_lng", Double.toString(world.delivery.lng()));
    }

    @Test
    void pickupUpdatesTheTrackAndDeliveryRemovesIt() throws Exception {
        UUID orderId = world.readyOrder();
        world.assign(orderId, rider);

        world.move(rider, orderId, OrderStatus.PICKED_UP);
        assertThat(track(orderId)).containsEntry("status", "PICKED_UP");

        world.move(rider, orderId, OrderStatus.DELIVERED);
        assertThat(isActive(orderId)).isFalse();
        assertThat(track(orderId)).isEmpty();
    }

    @Test
    void cancellingAnAssignedOrderRemovesIt() throws Exception {
        UUID orderId = world.readyOrder();
        world.assign(orderId, rider);

        world.move(world.orders.admin(), orderId, OrderStatus.CANCELLED);

        assertThat(isActive(orderId)).isFalse();
        assertThat(track(orderId)).isEmpty();
    }

    @Test
    void aPickupOrderTracksWithoutADeliveryPoint() {
        UUID orderId = world.orderIn(OrderStatus.READY, null);

        world.assign(orderId, rider);

        assertThat(track(orderId)).containsKeys("rider_id", "status", "restaurant_lat", "restaurant_lng")
                .doesNotContainKeys("delivery_lat", "delivery_lng");
    }

    @Test
    void aPingFromARiderWithNoActiveOrderPublishesNothing() throws Exception {
        List<String> channels = new CopyOnWriteArrayList<>();
        MessageListener listener = (message, pattern) ->
                channels.add(new String(message.getChannel(), StandardCharsets.UTF_8));
        container.addMessageListener(listener, new PatternTopic("order:*"));
        try {
            Actor busy = world.orders.rider();
            UUID busyOrder = world.readyOrder();
            world.assign(busyOrder, busy);
            await().atMost(Duration.ofSeconds(5)).until(() -> channels.contains("order:" + busyOrder));
            channels.clear();

            world.ping(rider, world.center);
            world.ping(busy, world.center.destination(0, 100));

            await().atMost(Duration.ofSeconds(5)).until(() -> !channels.isEmpty());
            assertThat(channels).containsOnly("order:" + busyOrder);
        } finally {
            container.removeMessageListener(listener);
        }
    }

    @Test
    void aPingForAnUntrackedRiderLeavesRedisTrackingKeysAlone() throws Exception {
        world.ping(rider, new GeoPoint(world.center.lat(), world.center.lng()));

        assertThat(redis.hasKey(TrackingStore.activeOrdersKey(rider.id()))).isFalse();
    }

    @Test
    void aPingDropsActiveOrdersWhoseTrackIsGone() throws Exception {
        UUID orderId = world.readyOrder();
        world.assign(orderId, rider);
        UUID orphan = UUID.randomUUID();
        redis.opsForSet().add(TrackingStore.activeOrdersKey(rider.id()), orphan.toString());

        world.ping(rider, world.center);

        assertThat(redis.opsForSet().members(TrackingStore.activeOrdersKey(rider.id())))
                .containsExactly(orderId.toString());
    }
}
