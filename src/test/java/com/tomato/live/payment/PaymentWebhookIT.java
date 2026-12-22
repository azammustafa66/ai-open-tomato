package com.tomato.live.payment;

import static com.tomato.live.support.WebhookSigner.HEADER;
import static com.tomato.live.support.WebhookSigner.TEST_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import com.tomato.live.support.WebhookSigner;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** POST /api/payments/webhook: signature, replay protection, mark-paid compare-and-set and outcomes. */
@IntegrationTest
class PaymentWebhookIT {

    private static final String URL = "/api/payments/webhook";
    private static final String PAID_AMOUNT = "10.00";
    private static final int PARALLEL = 20;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;

    private OrderWorld world;
    private Actor customer;
    private Actor restaurant;

    @BeforeEach
    void setUp() {
        world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
        customer = world.customer();
        restaurant = world.restaurant();
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private UUID placedOrder() {
        return world.insertOrder(customer, restaurant, null, OrderStatus.PLACED, "PENDING");
    }

    private static String newEventId() {
        return "evt_" + UUID.randomUUID();
    }

    private static String body(String eventId, String type, Object orderId, String amount) {
        return """
                {"id": "%s", "type": "%s", "data": {"order_id": "%s", "amount": %s}}"""
                .formatted(eventId, type, orderId, amount);
    }

    private static String succeeded(String eventId, Object orderId, String amount) {
        return body(eventId, "payment.succeeded", orderId, amount);
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private ResultActions deliver(String body) throws Exception {
        return deliver(body, WebhookSigner.header(TEST_SECRET, now(), body));
    }

    private ResultActions deliver(String body, String signature) throws Exception {
        var request = post(URL).contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            request = request.header(HEADER, signature);
        }
        return mvc.perform(request);
    }

    private ResultActions accept(UUID orderId) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", orderId)
                .header(HttpHeaders.AUTHORIZATION, restaurant.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"ACCEPTED\"}"));
    }

    private String paymentStatusOf(UUID orderId) {
        return jdbc.sql("SELECT payment_status FROM orders WHERE id = :id").param("id", orderId)
                .query(String.class).single();
    }

    private int storedEvents(String eventId) {
        return jdbc.sql("SELECT count(*) FROM payment_events WHERE event_id = :id").param("id", eventId)
                .query(Integer.class).single();
    }

    private Map<String, Object> storedEvent(String eventId) {
        return jdbc.sql("SELECT type, order_id, amount_cents, outcome FROM payment_events WHERE event_id = :id")
                .param("id", eventId).query().singleRow();
    }

    private int paymentOrderEvents(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM order_events WHERE order_id = :id AND type = 'PAYMENT'")
                .param("id", orderId).query(Integer.class).single();
    }

    // ---- signature ----------------------------------------------------------------------------------------

    @Nested
    class Signature {

        private UUID orderId;
        private String eventId;
        private String body;

        @BeforeEach
        void event() {
            orderId = placedOrder();
            eventId = newEventId();
            body = succeeded(eventId, orderId, PAID_AMOUNT);
        }

        private void rejectedWith401(String signature, String sentBody) throws Exception {
            deliver(sentBody, signature)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"))
                    .andExpect(jsonPath("$.detail").isNotEmpty())
                    .andExpect(jsonPath("$.instance").value(URL));
            assertThat(storedEvents(eventId)).isZero();
            assertThat(paymentStatusOf(orderId)).isEqualTo("PENDING");
        }

        @Test
        void forgedSignatureIs401() throws Exception {
            rejectedWith401("t=" + now() + ",v1=" + "ab".repeat(32), body);
        }

        @Test
        void wrongSecretIs401() throws Exception {
            rejectedWith401(WebhookSigner.header("whsec_attacker", now(), body), body);
        }

        @Test
        void staleTimestampIs401() throws Exception {
            rejectedWith401(WebhookSigner.header(TEST_SECRET, now() - 301, body), body);
        }

        @Test
        void futureTimestampIs401() throws Exception {
            rejectedWith401(WebhookSigner.header(TEST_SECRET, now() + 301, body), body);
        }

        @Test
        void tamperedBodyIs401() throws Exception {
            String signature = WebhookSigner.header(TEST_SECRET, now(), body);
            rejectedWith401(signature, body.replace(PAID_AMOUNT, "0.01"));
        }

        @Test
        void missingHeaderIs401() throws Exception {
            rejectedWith401(null, body);
        }

        @ParameterizedTest
        @ValueSource(strings = {"garbage", "t=,v1=", "v1=00", "t=123", "t=abc,v1=00"})
        void malformedHeaderIs401(String header) throws Exception {
            rejectedWith401(header, body);
        }

        @Test
        void invalidJsonWithABadSignatureIsStill401() throws Exception {
            rejectedWith401("garbage", "{not json");
        }

        @Test
        void noBearerTokenIsNeeded() throws Exception {
            deliver(body).andExpect(status().isOk());
        }
    }

    // ---- processing ---------------------------------------------------------------------------------------

    @Test
    void aValidEventMarksTheOrderPaidAndUnblocksAccept() throws Exception {
        UUID orderId = placedOrder();
        accept(orderId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_PENDING"));

        String eventId = newEventId();
        deliver(succeeded(eventId, orderId, PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event_id").value(eventId))
                .andExpect(jsonPath("$.outcome").value("APPLIED"));

        assertThat(paymentStatusOf(orderId)).isEqualTo("PAID");
        assertThat(world.statusOf(orderId)).isEqualTo("PLACED");
        assertThat(storedEvent(eventId)).containsEntry("type", "payment.succeeded")
                .containsEntry("order_id", orderId.toString())
                .containsEntry("amount_cents", 1_000L)
                .containsEntry("outcome", "APPLIED");
        Map<String, Object> audit = jdbc.sql("""
                SELECT from_status, to_status, actor_role, actor_id, data ->> 'event_id' AS event_id,
                       (data ->> 'amount_cents')::bigint AS amount_cents
                FROM order_events WHERE order_id = :id AND type = 'PAYMENT'""")
                .param("id", orderId).query().singleRow();
        assertThat(audit).containsEntry("actor_role", "SYSTEM").containsEntry("event_id", eventId)
                .containsEntry("amount_cents", 1_000L);
        assertThat(audit.get("actor_id")).isNull();
        assertThat(audit.get("from_status")).isNull();
        assertThat(audit.get("to_status")).isNull();

        accept(orderId).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.payment_status").value("PAID"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"10", "10.0", "10.00", "10.000", "1e1"})
    void equivalentDecimalAmountsMatchTheTotal(String amount) throws Exception {
        UUID orderId = placedOrder();
        deliver(succeeded(newEventId(), orderId, amount)).andExpect(jsonPath("$.outcome").value("APPLIED"));
        assertThat(paymentStatusOf(orderId)).isEqualTo("PAID");
    }

    @Test
    void replayingAnEventIdIs409WithNoSecondEffect() throws Exception {
        UUID orderId = placedOrder();
        String eventId = newEventId();
        String body = succeeded(eventId, orderId, PAID_AMOUNT);
        deliver(body).andExpect(status().isOk());
        int version = world.versionOf(orderId);

        deliver(body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EVENT"))
                .andExpect(jsonPath("$.instance").value(URL));
        UUID otherOrder = placedOrder();
        deliver(succeeded(eventId, otherOrder, PAID_AMOUNT)).andExpect(status().isConflict());

        assertThat(storedEvents(eventId)).isOne();
        assertThat(world.versionOf(orderId)).isEqualTo(version);
        assertThat(paymentOrderEvents(orderId)).isOne();
        assertThat(paymentStatusOf(otherOrder)).isEqualTo("PENDING");
    }

    @Test
    void replayingAFlaggedEventIsAlso409() throws Exception {
        String eventId = newEventId();
        String body = succeeded(eventId, UUID.randomUUID(), PAID_AMOUNT);
        deliver(body).andExpect(jsonPath("$.outcome").value("UNKNOWN_ORDER"));
        deliver(body).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_EVENT"));
    }

    @Test
    void twentyParallelDeliveriesOfOneEventApplyExactlyOnce() throws Exception {
        UUID orderId = placedOrder();
        String eventId = newEventId();
        String body = succeeded(eventId, orderId, PAID_AMOUNT);
        String signature = WebhookSigner.header(TEST_SECRET, now(), body);

        List<Integer> statuses = race(() -> deliver(body, signature).andReturn().getResponse().getStatus());

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(PARALLEL - 1);
        assertThat(storedEvent(eventId)).containsEntry("outcome", "APPLIED");
        assertThat(paymentStatusOf(orderId)).isEqualTo("PAID");
        assertThat(paymentOrderEvents(orderId)).isOne();
    }

    @Test
    void parallelDistinctEventsForOneOrderPayItOnce() throws Exception {
        UUID orderId = placedOrder();

        List<String> outcomes = race(() -> {
            String body = succeeded(newEventId(), orderId, PAID_AMOUNT);
            String json = deliver(body).andReturn().getResponse().getContentAsString();
            return json.replaceAll(".*\"outcome\"\\s*:\\s*\"([A-Z_]+)\".*", "$1");
        });

        assertThat(outcomes).filteredOn("APPLIED"::equals).hasSize(1);
        assertThat(outcomes).filteredOn("ALREADY_PAID"::equals).hasSize(PARALLEL - 1);
        assertThat(paymentOrderEvents(orderId)).isOne();
    }

    private <T> List<T> race(Callable<T> call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(PARALLEL)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < PARALLEL; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    // ---- flagged outcomes ---------------------------------------------------------------------------------

    @Test
    void amountMismatchIsStoredFlaggedAndLeavesTheOrderUnpaid() throws Exception {
        UUID orderId = placedOrder();
        String eventId = newEventId();
        deliver(succeeded(eventId, orderId, "9.99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("AMOUNT_MISMATCH"));

        assertThat(storedEvent(eventId)).containsEntry("outcome", "AMOUNT_MISMATCH")
                .containsEntry("amount_cents", 999L);
        assertThat(paymentStatusOf(orderId)).isEqualTo("PENDING");
        assertThat(paymentOrderEvents(orderId)).isZero();
        accept(orderId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_PENDING"));
    }

    @Test
    void anUnknownOrderIsStoredAndFlagged() throws Exception {
        String eventId = newEventId();
        UUID missing = UUID.randomUUID();
        deliver(succeeded(eventId, missing, PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UNKNOWN_ORDER"));
        assertThat(storedEvent(eventId)).containsEntry("order_id", missing.toString())
                .containsEntry("outcome", "UNKNOWN_ORDER");
    }

    @Test
    void aNonUuidOrderIdIsStoredRawAsUnknownOrder() throws Exception {
        String eventId = newEventId();
        deliver(succeeded(eventId, "order-42", PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UNKNOWN_ORDER"));
        assertThat(storedEvent(eventId)).containsEntry("order_id", "order-42");
    }

    @Test
    void otherEventTypesAreStoredAsIgnored() throws Exception {
        UUID orderId = placedOrder();
        String eventId = newEventId();
        deliver(body(eventId, "payment.failed", orderId, PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("IGNORED_TYPE"));
        assertThat(storedEvent(eventId)).containsEntry("type", "payment.failed")
                .containsEntry("order_id", orderId.toString())
                .containsEntry("amount_cents", 1_000L);
        assertThat(paymentStatusOf(orderId)).isEqualTo("PENDING");
    }

    @Test
    void ignoredTypesNeedNoValidData() throws Exception {
        String eventId = newEventId();
        deliver("{\"id\": \"%s\", \"type\": \"charge.refunded\"}".formatted(eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("IGNORED_TYPE"));
        Map<String, Object> stored = storedEvent(eventId);
        assertThat(stored.get("order_id")).isNull();
        assertThat(stored.get("amount_cents")).isNull();

        String other = newEventId();
        deliver("{\"id\": \"%s\", \"type\": \"x\", \"data\": {\"order_id\": \"o\", \"amount\": -3.333}}"
                .formatted(other))
                .andExpect(jsonPath("$.outcome").value("IGNORED_TYPE"));
        assertThat(storedEvent(other).get("amount_cents")).isNull();
    }

    @Test
    void aSecondEventForAPaidOrderIsFlaggedAlreadyPaid() throws Exception {
        UUID orderId = placedOrder();
        deliver(succeeded(newEventId(), orderId, PAID_AMOUNT)).andExpect(jsonPath("$.outcome").value("APPLIED"));
        int version = world.versionOf(orderId);

        String second = newEventId();
        deliver(succeeded(second, orderId, PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ALREADY_PAID"));
        deliver(succeeded(newEventId(), orderId, "1.00")).andExpect(jsonPath("$.outcome").value("ALREADY_PAID"));

        assertThat(storedEvent(second)).containsEntry("outcome", "ALREADY_PAID");
        assertThat(world.versionOf(orderId)).isEqualTo(version);
        assertThat(paymentOrderEvents(orderId)).isOne();
    }

    @Test
    void aCancelledOrderIsNotMarkedPaid() throws Exception {
        UUID orderId = world.insertOrder(customer, restaurant, null, OrderStatus.CANCELLED, "PENDING");
        String eventId = newEventId();
        deliver(succeeded(eventId, orderId, PAID_AMOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ORDER_CANCELLED"));
        assertThat(paymentStatusOf(orderId)).isEqualTo("PENDING");
        assertThat(storedEvent(eventId)).containsEntry("outcome", "ORDER_CANCELLED");
    }

    // ---- validation (correctly signed, so these are past the signature check) ------------------------------

    @Nested
    class Validation {

        private void invalid(String body, String field) throws Exception {
            deliver(body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[*].field").value(hasItem(field)));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "{not json", "[]", "null", "\"text\""})
        void unreadableBodiesAreMalformed(String body) throws Exception {
            deliver(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }

        @Test
        void missingIdIsRejected() throws Exception {
            invalid("{\"type\": \"payment.succeeded\", \"data\": {\"order_id\": \"%s\", \"amount\": 10}}"
                    .formatted(UUID.randomUUID()), "id");
        }

        @Test
        void blankIdIsRejected() throws Exception {
            invalid(succeeded("  ", UUID.randomUUID(), PAID_AMOUNT), "id");
        }

        @Test
        void overlongIdIsRejected() throws Exception {
            String id = "e".repeat(256);
            invalid(succeeded(id, UUID.randomUUID(), PAID_AMOUNT), "id");
            assertThat(storedEvents(id)).isZero();
        }

        @Test
        void missingTypeIsRejected() throws Exception {
            String id = newEventId();
            invalid("{\"id\": \"%s\", \"data\": {\"order_id\": \"%s\", \"amount\": 10}}"
                    .formatted(id, UUID.randomUUID()), "type");
            assertThat(storedEvents(id)).isZero();
        }

        @Test
        void missingDataIsRejected() throws Exception {
            String id = newEventId();
            invalid("{\"id\": \"%s\", \"type\": \"payment.succeeded\"}".formatted(id), "data");
            assertThat(storedEvents(id)).isZero();
        }

        @Test
        void missingOrderIdIsRejected() throws Exception {
            String id = newEventId();
            invalid("{\"id\": \"%s\", \"type\": \"payment.succeeded\", \"data\": {\"amount\": 10}}".formatted(id),
                    "data.order_id");
            assertThat(storedEvents(id)).isZero();
        }

        @Test
        void overlongOrderIdIsRejected() throws Exception {
            invalid(succeeded(newEventId(), "o".repeat(256), PAID_AMOUNT), "data.order_id");
        }

        @Test
        void missingAmountIsRejected() throws Exception {
            invalid("{\"id\": \"%s\", \"type\": \"payment.succeeded\", \"data\": {\"order_id\": \"%s\"}}"
                    .formatted(newEventId(), UUID.randomUUID()), "data.amount");
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-10.00", "10.001", "1e20"})
        void badAmountsAreRejected(String amount) throws Exception {
            String id = newEventId();
            UUID orderId = placedOrder();
            invalid(succeeded(id, orderId, amount), "data.amount");
            assertThat(storedEvents(id)).isZero();
            assertThat(paymentStatusOf(orderId)).isEqualTo("PENDING");
        }
    }
}
