package com.tomato.live.support;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.SupportWorld.Reply;
import com.tomato.live.support.agent.GroundingCheck;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** Tests run with OfflineGeminiConfig (every model call fails): every answer comes from the rules fallback and must agree with the order API. */
@IntegrationTest
class SupportFallbackIT {

    private static final Set<OrderStatus> FINISHED = EnumSet.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED);

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;

    private final GroundingCheck grounding = new GroundingCheck();
    private SupportWorld world;

    @BeforeEach
    void setUp() {
        world = SupportWorld.create(context, mvc);
    }

    private JsonNode askOk(UUID orderId, String question) throws Exception {
        Reply reply = world.ask(world.customer, orderId, question);
        assertThat(reply.status()).isEqualTo(200);
        return reply.body();
    }

    private void assertMatchesOrderApi(UUID orderId, OrderStatus status, JsonNode answer, String intent)
            throws Exception {
        Reply order = world.getOrder(world.customer, orderId);
        assertThat(order.status()).isEqualTo(200);
        String apiStatus = order.body().get("status").asString();

        assertThat(apiStatus).isEqualTo(status.name());
        assertThat(answer.get("facts").get("status").asString()).isEqualTo(apiStatus);
        assertThat(answer.get("source").asString()).isEqualTo("rules");
        assertThat(answer.get("intent").asString()).isEqualTo(intent);
        assertThat(grounding.mentioned(answer.get("answer").asString())).as(answer.toString())
                .isEqualTo(Set.of(status));
        JsonNode eta = answer.get("facts").get("eta_seconds");
        if (FINISHED.contains(status)) {
            assertThat(eta.isNull()).as("no ETA once finished").isTrue();
        } else {
            assertThat(eta.asLong()).isPositive();
        }
        assertThat(answer.get("facts").get("delay_reason").asString()).isNotBlank();
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void whereIsMyOrderMatchesTheOrderApi(OrderStatus status) throws Exception {
        UUID orderId = world.orderIn(status);

        assertMatchesOrderApi(orderId, status, askOk(orderId, "where is my order?"), "where");
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void whyIsItLateMatchesTheOrderApi(OrderStatus status) throws Exception {
        UUID orderId = world.orderIn(status);

        assertMatchesOrderApi(orderId, status, askOk(orderId, "why is it late?"), "why_late");
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void anyOtherQuestionStillStatesOnlyTheRealStatus(OrderStatus status) throws Exception {
        UUID orderId = world.orderIn(status);

        assertMatchesOrderApi(orderId, status, askOk(orderId, "can I add a drink?"), "other");
    }

    @Test
    void theAnswerFollowsTheOrderAsItMoves() throws Exception {
        UUID orderId = world.orderIn(OrderStatus.ACCEPTED);
        assertThat(askOk(orderId, "where is my order?").get("facts").get("status").asString()).isEqualTo("ACCEPTED");

        world.jdbc.sql("UPDATE orders SET status = 'READY', ready_at = now() WHERE id = :id").param("id", orderId)
                .update();

        assertMatchesOrderApi(orderId, OrderStatus.READY, askOk(orderId, "where is my order?"), "where");
    }

    @Test
    void whyLateNamesTheClassifiedReasonAndStoresIt() throws Exception {
        UUID orderId = world.orderIn(OrderStatus.PLACED);
        world.unpay(orderId);
        world.age(orderId, java.time.Duration.ofMinutes(10));

        JsonNode answer = askOk(orderId, "why is it late?");

        assertThat(answer.get("facts").get("delay_reason").asString()).isEqualTo("PAYMENT_PENDING");
        assertThat(answer.get("answer").asString()).contains("payment");
        assertThat(world.delayReasonOf(orderId)).isEqualTo("PAYMENT_PENDING");
    }

    @Test
    void anOnTimeOrderSaysSo() throws Exception {
        UUID orderId = world.orderIn(OrderStatus.ACCEPTED);

        JsonNode answer = askOk(orderId, "why is it late?");

        assertThat(answer.get("facts").get("delay_reason").asString()).isEqualTo("ON_TIME");
        assertThat(answer.get("answer").asString()).contains("on schedule");
    }
}
