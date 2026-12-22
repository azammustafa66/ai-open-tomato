package com.tomato.live.support;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.SupportWorld.Reply;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class SupportAccessIT {

    private static final String QUESTION = "where is my order?";

    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;

    private SupportWorld world;
    private Actor rider;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        world = SupportWorld.create(context, mvc);
        rider = world.orders.rider();
        orderId = world.order(OrderStatus.PICKED_UP, rider);
    }

    private static void assertNotFound(Reply reply) {
        assertThat(reply.status()).isEqualTo(404);
        assertThat(reply.body().get("code").asString()).isEqualTo("ORDER_NOT_FOUND");
        assertThat(reply.body().get("detail").asString()).isEqualTo("No such order");
    }

    private static void assertValidationFailed(Reply reply, String field) {
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(reply.body().get("errors").valueStream().map(e -> e.get("field").asString())).contains(field);
    }

    @Test
    void theOrdersCustomerGetsAnAnswer() throws Exception {
        Reply reply = world.ask(world.customer, orderId, QUESTION);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body().get("facts").get("status").asString()).isEqualTo("PICKED_UP");
    }

    @Test
    void anAdminGetsAnAnswerForAnyOrder() throws Exception {
        assertThat(world.ask(world.orders.admin(), orderId, QUESTION).status()).isEqualTo(200);
    }

    @Test
    void anotherCustomerGetsTheSame404AsAMissingOrder() throws Exception {
        assertNotFound(world.ask(world.orders.customer(), orderId, QUESTION));
    }

    @Test
    void theRestaurantGets404() throws Exception {
        assertNotFound(world.ask(world.restaurant, orderId, QUESTION));
    }

    @Test
    void theAssignedRiderAndOtherRidersGet404() throws Exception {
        assertNotFound(world.ask(rider, orderId, QUESTION));
        assertNotFound(world.ask(world.orders.rider(), orderId, QUESTION));
    }

    @Test
    void anUnknownOrderGets404() throws Exception {
        assertNotFound(world.ask(world.customer, UUID.randomUUID(), QUESTION));
        assertNotFound(world.ask(world.orders.admin(), UUID.randomUUID(), QUESTION));
    }

    @Test
    void noTokenGets401() throws Exception {
        Reply reply = world.ask(null, orderId, QUESTION);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body().get("code").asString()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void aMissingOrderIdOrBlankQuestionFailsValidation() throws Exception {
        String bearer = world.customer.bearer();

        assertValidationFailed(world.askRaw(bearer, "{\"question\": \"where?\"}"), "order_id");
        assertValidationFailed(world.askRaw(bearer, "{\"order_id\": \"" + orderId + "\", \"question\": \"  \"}"),
                "question");
        assertValidationFailed(world.askRaw(bearer, "{\"order_id\": \"" + orderId + "\"}"), "question");
    }

    @Test
    void aQuestionOver500CharactersFailsValidation() throws Exception {
        assertValidationFailed(world.ask(world.customer, orderId, "w".repeat(501)), "question");
        assertThat(world.ask(world.customer, orderId, "w".repeat(500)).status()).isEqualTo(200);
    }

    @Test
    void malformedJsonOrABadOrderIdIsMalformedRequest() throws Exception {
        Reply broken = world.askRaw(world.customer.bearer(), "{\"order_id\": ");
        Reply badId = world.askRaw(world.customer.bearer(), "{\"order_id\": \"nope\", \"question\": \"where?\"}");

        assertThat(broken.status()).isEqualTo(400);
        assertThat(broken.body().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
        assertThat(badId.status()).isEqualTo(400);
        assertThat(badId.body().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void opsDelaysIsForAdminsOnly() throws Exception {
        assertThat(world.delays(world.orders.admin()).status()).isEqualTo(200);
        assertThat(world.delays(null).status()).isEqualTo(401);
        for (Actor actor : new Actor[] {world.customer, world.restaurant, rider}) {
            Reply reply = world.delays(actor);
            assertThat(reply.status()).as("%s", actor.role()).isEqualTo(403);
            assertThat(reply.body().get("code").asString()).isEqualTo("FORBIDDEN");
        }
    }
}
