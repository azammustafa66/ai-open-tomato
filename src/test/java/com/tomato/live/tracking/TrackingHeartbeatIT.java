package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;


import com.tomato.live.tracking.stream.TrackingHub;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

@TrackingIntegrationTest
class TrackingHeartbeatIT {

    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired TrackingHub hub;

    private TrackingWorld world;

    @BeforeEach
    void setUp() {
        world = TrackingWorld.create(context, mvc);
    }

    private long channelSubscribers(UUID orderId) {
        byte[] channel = ("order:" + orderId).getBytes(StandardCharsets.UTF_8);
        Map<?, ?> reply = redis.execute((RedisCallback<Map<?, ?>>) connection -> {
            try {
                return ((RedisClusterAsyncCommands<byte[], byte[]>) connection.getNativeConnection())
                        .pubsubNumsub(channel).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return reply.values().stream().mapToLong(n -> ((Number) n).longValue()).sum();
    }

    @Test
    void anIdleStreamReceivesHeartbeatComments() {
        UUID orderId = world.readyOrder();

        try (SseClient stream = SseClient.open(port, orderId, world.customer.bearer())) {
            stream.expect("snapshot");

            SseClient.SseFrame frame = stream.nextAny();
            assertThat(frame.isComment()).isTrue();
            assertThat(frame.comment()).isEqualTo("heartbeat");
            assertThat(stream.nextAny().comment()).isEqualTo("heartbeat");
        }
    }

    @Test
    void theChannelIsSubscribedWhileAClientListensAndReleasedWhenItLeaves() {
        UUID orderId = world.readyOrder();

        try (SseClient stream = SseClient.open(port, orderId, world.customer.bearer())) {
            stream.expect("snapshot");
            assertThat(hub.subscriberCount(orderId)).isEqualTo(1);
            assertThat(channelSubscribers(orderId)).isEqualTo(1);
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(hub.subscriberCount(orderId)).isZero();
            assertThat(channelSubscribers(orderId)).isZero();
        });
    }

    @Test
    void aFinishedStreamReleasesItsSubscription() throws Exception {
        UUID orderId = world.readyOrder();

        try (SseClient stream = SseClient.open(port, orderId, world.customer.bearer())) {
            stream.expect("snapshot");
            world.move(world.orders.admin(), orderId, com.tomato.live.order.model.OrderStatus.CANCELLED);
            stream.expect("status");
            stream.assertEnds();
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(hub.subscriberCount(orderId)).isZero();
            assertThat(channelSubscribers(orderId)).isZero();
        });
    }
}
