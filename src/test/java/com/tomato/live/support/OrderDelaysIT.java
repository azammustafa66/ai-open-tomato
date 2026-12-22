package com.tomato.live.support;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.SupportWorld.Reply;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.support.service.DelaySweeper;
import com.tomato.live.support.service.OrderDelays;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** The classifier against real rows: delay_reason is written, the sweeper runs, GET /api/ops/delays lists them. */
@IntegrationTest
class OrderDelaysIT {

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired OrderDelays delays;
    @Autowired DelaySweeper sweeper;

    private SupportWorld world;

    @BeforeEach
    void setUp() {
        world = SupportWorld.create(context, mvc);
    }

    private UUID readyWithExpiredOffer() {
        UUID orderId = world.order(OrderStatus.READY, null);
        Actor rider = world.orders.rider();
        world.jdbc.sql("""
                INSERT INTO offers (id, order_id, rider_id, state, expires_at, decided_at)
                VALUES (:id, :orderId, :riderId, 'EXPIRED', now() - interval '1 minute', now())""")
                .param("id", UUID.randomUUID())
                .param("orderId", orderId)
                .param("riderId", rider.id())
                .update();
        return orderId;
    }

    private static List<String> idsUnder(JsonNode body, String reason) {
        return body.get("reasons").valueStream()
                .filter(group -> group.get("reason").asString().equals(reason))
                .flatMap(group -> group.get("orders").valueStream())
                .map(order -> order.get("order_id").asString())
                .toList();
    }

    @Test
    void refreshWritesTheReasonWithoutTouchingTheOrdersVersion() {
        UUID orderId = readyWithExpiredOffer();
        int version = world.orders.versionOf(orderId);

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.NO_RIDER_AVAILABLE);

        assertThat(world.delayReasonOf(orderId)).isEqualTo("NO_RIDER_AVAILABLE");
        assertThat(world.orders.versionOf(orderId)).isEqualTo(version);
    }

    @Test
    void dispatchRetriesCountTowardsNoRider() {
        UUID orderId = world.order(OrderStatus.READY, null);
        world.jdbc.sql("INSERT INTO dispatch_jobs (kind, order_id, attempts) VALUES ('DISPATCH', :id, 3)")
                .param("id", orderId)
                .update();

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
    }

    @Test
    void aReadyOrderWaitingTooLongForARiderIsNoRider() {
        UUID orderId = world.order(OrderStatus.READY, null);
        world.readySince(orderId, Duration.ofMinutes(3));

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
    }

    @Test
    void aSlowKitchenFromTheTimelineIsKitchenDelay() {
        UUID orderId = world.order(OrderStatus.ACCEPTED, null);
        world.jdbc.sql("""
                INSERT INTO order_events (order_id, type, from_status, to_status, actor_role, actor_id, at)
                VALUES (:id, 'STATUS_CHANGED', 'PLACED', 'ACCEPTED', 'RESTAURANT', :actor, now() - interval '25 minutes')""")
                .param("id", orderId)
                .param("actor", world.restaurant.id())
                .update();

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.KITCHEN_DELAY);
    }

    @Test
    void aLateOrderThatRecoversGoesBackToOnTime() {
        UUID orderId = world.order(OrderStatus.READY, null);
        world.readySince(orderId, Duration.ofMinutes(3));
        delays.refresh(orderId);

        world.readySince(orderId, Duration.ZERO);

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.ON_TIME);
        assertThat(world.delayReasonOf(orderId)).isEqualTo("ON_TIME");
    }

    @Test
    void aFinishedOrderKeepsItsLastStoredReason() {
        UUID orderId = readyWithExpiredOffer();
        delays.refresh(orderId);
        world.jdbc.sql("UPDATE orders SET status = 'DELIVERED' WHERE id = :id").param("id", orderId).update();

        assertThat(delays.refresh(orderId)).isEqualTo(DelayReason.ON_TIME);

        assertThat(world.delayReasonOf(orderId)).isEqualTo("NO_RIDER_AVAILABLE");
    }

    @Test
    void theSweeperClassifiesActiveOrdersAndOpsDelaysListsTheLateOnes() throws Exception {
        UUID noRider = readyWithExpiredOffer();
        UUID unpaid = world.orderIn(OrderStatus.PLACED);
        world.unpay(unpaid);
        world.age(unpaid, Duration.ofMinutes(6));
        UUID onTime = world.orderIn(OrderStatus.ACCEPTED);

        sweeper.sweep();

        Reply reply = world.delays(world.orders.admin());
        assertThat(reply.status()).isEqualTo(200);
        JsonNode body = reply.body();
        assertThat(idsUnder(body, "NO_RIDER_AVAILABLE")).contains(noRider.toString());
        assertThat(idsUnder(body, "PAYMENT_PENDING")).contains(unpaid.toString());
        assertThat(body.toString()).doesNotContain(onTime.toString());
        assertThat(world.delayReasonOf(onTime)).isEqualTo("ON_TIME");
        List<String> reasons = body.get("reasons").valueStream().map(g -> g.get("reason").asString()).toList();
        assertThat(reasons).containsExactly("PAYMENT_PENDING", "KITCHEN_DELAY", "NO_RIDER_AVAILABLE", "RIDER_DELAYED");
        int total = body.get("reasons").valueStream().mapToInt(g -> g.get("count").asInt()).sum();
        assertThat(body.get("total").asInt()).isEqualTo(total);
        JsonNode first = body.get("reasons").valueStream()
                .filter(g -> g.get("reason").asString().equals("PAYMENT_PENDING"))
                .findFirst().orElseThrow().get("orders").get(0);
        assertThat(first.has("status")).isTrue();
        assertThat(first.has("classified_at")).isTrue();
    }

    @Test
    void opsDelaysLeavesOutFinishedOrders() throws Exception {
        UUID orderId = readyWithExpiredOffer();
        delays.refresh(orderId);
        world.jdbc.sql("UPDATE orders SET status = 'CANCELLED' WHERE id = :id").param("id", orderId).update();

        assertThat(world.delays(world.orders.admin()).body().toString()).doesNotContain(orderId.toString());
    }
}
