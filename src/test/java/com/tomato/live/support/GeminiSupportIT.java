package com.tomato.live.support;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.model.Role;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderTracking;
import com.tomato.live.support.agent.AnswerTemplates;
import com.tomato.live.support.agent.FallbackSupportAgent;
import com.tomato.live.support.agent.GeminiSupportAgent;
import com.tomato.live.support.agent.GroundingCheck;
import com.tomato.live.support.agent.SupportToolsFactory;
import com.tomato.live.support.dto.AskRequest;
import com.tomato.live.support.dto.SupportAnswer;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.support.model.Intent;
import com.tomato.live.support.service.IntentClassifier;
import com.tomato.live.support.service.SupportService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/** The Gemini path with a scripted ChatModel: the real tools, tool loop, grounding check and fallback. */
@IntegrationTest
class GeminiSupportIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Map<OrderStatus, String> SAYS = Map.of(
            OrderStatus.PLACED, "Your order was placed and awaits the restaurant.",
            OrderStatus.ACCEPTED, "The restaurant accepted it and is preparing it now.",
            OrderStatus.READY, "Your food is ready for the rider.",
            OrderStatus.PICKED_UP, "Your rider picked up the order and is on the way.",
            OrderStatus.DELIVERED, "It was delivered.",
            OrderStatus.CANCELLED, "It was cancelled.");

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired OrderTracking orders;
    @Autowired SupportToolsFactory tools;
    @Autowired FallbackSupportAgent fallback;

    private final GroundingCheck grounding = new GroundingCheck();
    private SupportWorld world;
    private CurrentActor customer;

    @BeforeEach
    void setUp() {
        world = SupportWorld.create(context, mvc);
        customer = new CurrentActor(UUID.randomUUID(), Role.CUSTOMER, world.customer.id());
    }

    private SupportService serviceWith(ScriptedChatModel model, Duration timeout) {
        return new SupportService(orders, tools, new IntentClassifier(), fallback, grounding,
                new GeminiSupportAgent(model, timeout));
    }

    private SupportAnswer ask(ScriptedChatModel model, UUID orderId, String question) {
        return serviceWith(model, TIMEOUT).ask(customer, new AskRequest(orderId, question));
    }

    private static String statusSaid(Map<String, String> results) {
        String status = results.getOrDefault("get_order_status", "");
        return SAYS.entrySet().stream()
                .filter(e -> status.contains("\"" + e.getKey().name() + "\""))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse("I could not find your order.");
    }

    @Test
    void theModelGetsAllFourToolsAndItsAnswerComesBackWithFactsFromThem() {
        UUID orderId = world.order(OrderStatus.PICKED_UP, world.orders.rider());
        ScriptedChatModel model = ScriptedChatModel.calling(List.of("get_order_status", "get_rider_eta"),
                GeminiSupportIT::statusSaid);

        SupportAnswer answer = ask(model, orderId, "where is my order?");

        assertThat(model.offeredTools).containsExactlyInAnyOrder("get_order_status", "get_order_timeline",
                "get_rider_eta", "get_delay_reason");
        assertThat(model.executedTools).containsExactly("get_order_status", "get_rider_eta");
        assertThat(model.toolResults.get("get_order_status")).contains(orderId.toString()).contains("\"PICKED_UP\"");
        assertThat(model.systemPrompts).hasSize(2).allSatisfy(prompt -> assertThat(prompt)
                .contains("only").contains("tool").contains("Never state a status"));
        assertThat(answer.source()).isEqualTo("gemini");
        assertThat(answer.answer()).isEqualTo(SAYS.get(OrderStatus.PICKED_UP));
        assertThat(answer.intent()).isEqualTo(Intent.WHERE);
        assertThat(answer.facts().status()).isEqualTo(OrderStatus.PICKED_UP);
        assertThat(answer.facts().etaSeconds()).isPositive();
        assertThat(model.toolResults.get("get_rider_eta")).contains(answer.facts().etaSeconds().toString());
    }

    @Test
    void theTimelineAndDelayToolsReadTheSameOrder() {
        UUID orderId = world.order(OrderStatus.ACCEPTED, null);
        ScriptedChatModel model = ScriptedChatModel.calling(List.of("get_order_status", "get_order_timeline",
                "get_delay_reason"), results -> "The restaurant accepted it.");

        SupportAnswer answer = ask(model, orderId, "why is it late?");

        assertThat(model.executedTools).containsExactly("get_order_status", "get_order_timeline", "get_delay_reason");
        assertThat(model.toolResults.get("get_delay_reason")).contains("ON_TIME");
        assertThat(answer.facts().delayReason()).isEqualTo(DelayReason.ON_TIME);
        assertThat(answer.source()).isEqualTo("gemini");
    }

    @Test
    void factsAreFilledFromTheToolsEvenWhenTheModelCallsNone() {
        UUID orderId = world.order(OrderStatus.READY, null);

        SupportAnswer answer = ask(ScriptedChatModel.answering("Your food is ready."), orderId, "where is it?");

        assertThat(answer.source()).isEqualTo("gemini");
        assertThat(answer.facts().status()).isEqualTo(OrderStatus.READY);
        assertThat(answer.facts().etaSeconds()).isPositive();
        assertThat(answer.facts().delayReason()).isEqualTo(DelayReason.ON_TIME);
    }

    @Test
    void whenTheModelThrowsTheRulesAnswer() {
        UUID orderId = world.order(OrderStatus.PICKED_UP, world.orders.rider());

        SupportAnswer answer = ask(ScriptedChatModel.failing(new IllegalStateException("quota")), orderId,
                "where is my order?");

        assertThat(answer.source()).isEqualTo("rules");
        assertThat(answer.facts().status()).isEqualTo(OrderStatus.PICKED_UP);
        assertThat(answer.answer()).isEqualTo(new AnswerTemplates().answer(Intent.WHERE, answer.facts()));
    }

    @Test
    void whenTheModelIsTooSlowTheRulesAnswerWithinTheTimeout() {
        UUID orderId = world.order(OrderStatus.PICKED_UP, world.orders.rider());
        long started = System.nanoTime();

        SupportAnswer answer = serviceWith(ScriptedChatModel.slow(Duration.ofSeconds(10)), Duration.ofMillis(300))
                .ask(customer, new AskRequest(orderId, "where is my order?"));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(answer.source()).isEqualTo("rules");
    }

    @Test
    void aBlankModelAnswerFallsBack() {
        UUID orderId = world.order(OrderStatus.ACCEPTED, null);

        assertThat(ask(ScriptedChatModel.answering("  "), orderId, "where?").source()).isEqualTo("rules");
    }

    @Test
    void aModelAnswerNamingAnotherStatusIsReplacedByTheRules() {
        UUID orderId = world.order(OrderStatus.PICKED_UP, world.orders.rider());

        SupportAnswer answer = ask(ScriptedChatModel.answering("Good news: it has been delivered!"), orderId,
                "where is my order?");

        assertThat(answer.source()).isEqualTo("rules");
        assertThat(grounding.mentioned(answer.answer())).isEqualTo(Set.of(OrderStatus.PICKED_UP));
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void groundedModelAnswersPassForEveryStatus(OrderStatus status) {
        UUID orderId = world.orderIn(status);
        ScriptedChatModel model = ScriptedChatModel.calling(List.of("get_order_status"), GeminiSupportIT::statusSaid);

        SupportAnswer answer = ask(model, orderId, "where is my order?");

        assertThat(answer.source()).isEqualTo("gemini");
        assertThat(answer.facts().status()).isEqualTo(status);
        assertThat(grounding.mentioned(answer.answer())).isEqualTo(Set.of(answer.facts().status()));
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void noAnswerFromEitherSourceStatesAStatusAbsentFromFacts(OrderStatus status) {
        UUID orderId = world.orderIn(status);
        for (String question : List.of("where is my order?", "why is it late?", "hi")) {
            SupportAnswer answer = ask(ScriptedChatModel.answering("It has been delivered."), orderId, question);

            assertThat(answer.facts().status()).isEqualTo(status);
            assertThat(grounding.isGrounded(answer.answer(), answer.facts().status())).as(answer.toString()).isTrue();
            assertThat(answer.source()).isEqualTo(status == OrderStatus.DELIVERED ? "gemini" : "rules");
        }
    }

    @Test
    void anotherCustomersOrderIsNotFoundBeforeTheModelIsCalled() {
        UUID orderId = world.order(OrderStatus.PICKED_UP, world.orders.rider());
        ScriptedChatModel model = ScriptedChatModel.answering("It was delivered.");
        CurrentActor stranger = new CurrentActor(UUID.randomUUID(), Role.CUSTOMER, UUID.randomUUID());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> serviceWith(model, TIMEOUT)
                        .ask(stranger, new AskRequest(orderId, "where?")))
                .isInstanceOf(com.tomato.live.common.exception.ApiException.class)
                .hasMessage("No such order");
        assertThat(model.systemPrompts).isEmpty();
    }
}
