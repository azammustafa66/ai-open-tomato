package com.tomato.live.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** POST /api/orders: creation, the Idempotency-Key contract, validation and who may create. */
@IntegrationTest
class OrderCreateIT {

    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final int PARALLEL_REQUESTS = 20;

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

    private String body(String restaurantId) {
        return """
                {"restaurant_id": "%s",
                 "items": [{"name": "Dosa", "quantity": 2, "price": 4.50}, {"name": "Tea", "quantity": 1, "price": 1.2}],
                 "total": 10.20,
                 "delivery": {"lat": 12.98, "lng": 77.6}}""".formatted(restaurantId);
    }

    private ResultActions create(Actor actor, String key, String json) throws Exception {
        var request = post("/api/orders")
                .header(HttpHeaders.AUTHORIZATION, actor.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json);
        if (key != null) {
            request.header(KEY_HEADER, key);
        }
        return mvc.perform(request);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static String idOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private int ordersOf(Actor actor) {
        return jdbc.sql("SELECT count(*) FROM orders WHERE customer_id = :id")
                .param("id", actor.id())
                .query(Integer.class)
                .single();
    }

    @Test
    void customerCreatesAPlacedUnpaidOrder() throws Exception {
        MvcResult result = create(customer, newKey(), body(restaurant.id().toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.payment_status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(10.20))
                .andExpect(jsonPath("$.customer_id").value(customer.id().toString()))
                .andExpect(jsonPath("$.restaurant_id").value(restaurant.id().toString()))
                .andExpect(jsonPath("$.rider_id").value((Object) null))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].name").value("Dosa"))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].price").value(4.50))
                .andExpect(jsonPath("$.items[1].name").value("Tea"))
                .andExpect(jsonPath("$.items[1].price").value(1.20))
                .andExpect(jsonPath("$.delivery.lat").value(12.98))
                .andExpect(jsonPath("$.delivery.lng").value(77.6))
                .andExpect(jsonPath("$.created_at").isString())
                .andExpect(jsonPath("$.updated_at").isString())
                .andReturn();

        UUID orderId = UUID.fromString(idOf(result));
        assertThat(world.statusOf(orderId)).isEqualTo("PLACED");
        assertThat(jdbc.sql("SELECT total_cents FROM orders WHERE id = :id").param("id", orderId).query(Long.class).single())
                .isEqualTo(1020L);
        assertThat(jdbc.sql("SELECT type || ':' || coalesce(from_status, '-') || '>' || to_status || ':' || actor_role "
                        + "FROM order_events WHERE order_id = :id")
                .param("id", orderId).query(String.class).list())
                .containsExactly("CREATED:->PLACED:CUSTOMER");
    }

    @Test
    void totalOnlyOrderHasNoItemsAndNoDelivery() throws Exception {
        create(customer, newKey(), "{\"restaurant_id\": \"%s\", \"total\": 25}".formatted(restaurant.id()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.total").value(25.0))
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.delivery").value((Object) null));
    }

    @Test
    void sameKeyAndSameBodyReplaysTheOriginalOrder() throws Exception {
        String key = newKey();
        String first = idOf(create(customer, key, body(restaurant.id().toString())).andReturn());

        // Same order written differently: key order, whitespace, 4.5 vs 4.50, total omitted.
        String sameOrder = """
                {"delivery":{"lng":77.60,"lat":12.98},"items":[{"price":4.5,"quantity":2,"name":"Dosa"},
                {"quantity":1,"name":"Tea","price":1.20}],"restaurant_id":"%s"}""".formatted(restaurant.id());
        create(customer, key, sameOrder)
                .andExpect(status().isCreated())
                .andExpect(header().string(REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(first))
                .andExpect(jsonPath("$.status").value("PLACED"));

        assertThat(ordersOf(customer)).isEqualTo(1);
    }

    @Test
    void replayReturnsTheOrdersCurrentState() throws Exception {
        String key = newKey();
        UUID orderId = UUID.fromString(idOf(create(customer, key, body(restaurant.id().toString())).andReturn()));
        jdbc.sql("UPDATE orders SET status = 'CANCELLED' WHERE id = :id").param("id", orderId).update();

        create(customer, key, body(restaurant.id().toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void sameKeyWithADifferentBodyIsRejected() throws Exception {
        String key = newKey();
        create(customer, key, body(restaurant.id().toString())).andExpect(status().isCreated());

        String different = body(restaurant.id().toString()).replace("\"quantity\": 2", "\"quantity\": 3")
                .replace("10.20", "14.70");
        create(customer, key, different)
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("application/problem+json")))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.instance").value("/api/orders"));

        assertThat(ordersOf(customer)).isEqualTo(1);
    }

    @Test
    void keysAreScopedPerCustomer() throws Exception {
        String key = newKey();
        Actor other = world.customer();

        String mine = idOf(create(customer, key, body(restaurant.id().toString())).andReturn());
        String theirs = idOf(create(other, key, body(restaurant.id().toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED_HEADER))
                .andReturn());

        assertThat(theirs).isNotEqualTo(mine);
    }

    @Test
    void parallelRequestsWithOneKeyCreateExactlyOneOrder() throws Exception {
        String key = newKey();
        String json = body(restaurant.id().toString());
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<MvcResult>> calls = new ArrayList<>();
        for (int i = 0; i < PARALLEL_REQUESTS; i++) {
            calls.add(() -> {
                start.await();
                return create(customer, key, json).andReturn();
            });
        }

        List<MvcResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_REQUESTS)) {
            List<Future<MvcResult>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<MvcResult> future : futures) {
                results.add(future.get());
            }
        }

        assertThat(results).extracting(r -> r.getResponse().getStatus()).containsOnly(201);
        assertThat(results.stream().map(r -> {
            try {
                return idOf(r);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).collect(Collectors.toSet())).hasSize(1);
        assertThat(results).filteredOn(r -> r.getResponse().getHeader(REPLAYED_HEADER) == null).hasSize(1);
        assertThat(ordersOf(customer)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM order_events e JOIN orders o ON o.id = e.order_id "
                        + "WHERE o.customer_id = :id")
                .param("id", customer.id()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void missingKeyIsRejected() throws Exception {
        create(customer, null, body(restaurant.id().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"))
                .andExpect(jsonPath("$.instance").value("/api/orders"));

        assertThat(ordersOf(customer)).isZero();
    }

    @Test
    void blankKeyIsRejected() throws Exception {
        create(customer, "   ", body(restaurant.id().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void overlongKeyIsAValidationError() throws Exception {
        create(customer, "k".repeat(256), body(restaurant.id().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
    }

    @Test
    void missingKeyIsReportedBeforeAnInvalidOrMalformedBody() throws Exception {
        create(customer, null, "{\"restaurant_id\": null}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        create(customer, null, "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void wrongRoleIsForbiddenBeforeTheKeyIsChecked() throws Exception {
        create(restaurant, null, "{not json")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        create(customer, newKey(), "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        create(customer, newKey(), "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void invalidBodyNeverConsumesTheKey() throws Exception {
        String key = newKey();
        create(customer, key, "{\"restaurant_id\": \"%s\"}".formatted(restaurant.id()))
                .andExpect(status().isBadRequest());

        create(customer, key, body(restaurant.id().toString()))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED_HEADER));
    }

    @Test
    void unknownRestaurantIsNotFoundAndDoesNotConsumeTheKey() throws Exception {
        String key = newKey();
        create(customer, key, body(UUID.randomUUID().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESTAURANT_NOT_FOUND"));

        create(customer, key, body(restaurant.id().toString())).andExpect(status().isCreated());
        assertThat(ordersOf(customer)).isEqualTo(1);
    }

    @Test
    void onlyCustomersMayCreate() throws Exception {
        for (Actor actor : List.of(restaurant, world.rider(), world.admin())) {
            create(actor, newKey(), body(restaurant.id().toString()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE restaurant_id = :id")
                .param("id", restaurant.id()).query(Integer.class).single()).isZero();
    }

    @Test
    void anonymousCallerIsUnauthorized() throws Exception {
        mvc.perform(post("/api/orders")
                        .header(KEY_HEADER, newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(restaurant.id().toString())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private static String item(String name, Object quantity, Object price) {
        return "{\"name\": %s, \"quantity\": %s, \"price\": %s}".formatted(name, quantity, price);
    }

    private static String order(String restaurantId, String items, String total, String delivery) {
        StringBuilder json = new StringBuilder("{\"restaurant_id\": ").append(restaurantId);
        if (items != null) {
            json.append(", \"items\": ").append(items);
        }
        if (total != null) {
            json.append(", \"total\": ").append(total);
        }
        if (delivery != null) {
            json.append(", \"delivery\": ").append(delivery);
        }
        return json.append('}').toString();
    }

    /** {@code RID} is replaced by a real restaurant id in quotes. */
    static Stream<Arguments> invalidBodies() {
        String ok = item("\"Dosa\"", 1, "5.00");
        String manyItems = IntStream.range(0, 51).mapToObj(i -> ok).collect(Collectors.joining(",", "[", "]"));
        return Stream.of(
                Arguments.of("missing restaurant", order("null", "[" + ok + "]", null, null), "restaurant_id"),
                Arguments.of("neither items nor total", order("RID", null, null, null), "items"),
                Arguments.of("empty items, no total", order("RID", "[]", null, null), "items"),
                Arguments.of("51 items", order("RID", manyItems, null, null), "items"),
                Arguments.of("null item", order("RID", "[null]", null, null), "items[0]"),
                Arguments.of("blank name", order("RID", "[" + item("\" \"", 1, "5") + "]", null, null), "items[0].name"),
                Arguments.of("name too long", order("RID", "[" + item("\"" + "n".repeat(121) + "\"", 1, "5") + "]", null, null),
                        "items[0].name"),
                Arguments.of("quantity 0", order("RID", "[" + item("\"A\"", 0, "5") + "]", null, null), "items[0].quantity"),
                Arguments.of("quantity 101", order("RID", "[" + item("\"A\"", 101, "5") + "]", null, null), "items[0].quantity"),
                Arguments.of("missing quantity", order("RID", "[" + item("\"A\"", "null", "5") + "]", null, null),
                        "items[0].quantity"),
                Arguments.of("price 0", order("RID", "[" + item("\"A\"", 1, "0") + "]", null, null), "items[0].price"),
                Arguments.of("negative price", order("RID", "[" + item("\"A\"", 1, "-1") + "]", null, null), "items[0].price"),
                Arguments.of("price with 3 decimals", order("RID", "[" + item("\"A\"", 1, "1.005") + "]", null, null),
                        "items[0].price"),
                Arguments.of("total 0", order("RID", null, "0", null), "total"),
                Arguments.of("total with 3 decimals", order("RID", null, "9.999", null), "total"),
                Arguments.of("total over the limit", order("RID", null, "100000.01", null), "total"),
                Arguments.of("item sum over the limit", order("RID", "[" + item("\"A\"", 100, "1000.01") + "]", null, null),
                        "total"),
                Arguments.of("total not equal to the item sum", order("RID", "[" + ok + "]", "6.00", null), "total"),
                Arguments.of("delivery lat out of range", order("RID", null, "5", "{\"lat\": 91, \"lng\": 0}"), "delivery.lat"),
                Arguments.of("delivery without lng", order("RID", null, "5", "{\"lat\": 1}"), "delivery.lng"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void invalidBodyIsAValidationError(String scenario, String json, String field) throws Exception {
        create(customer, newKey(), json.replace("RID", "\"" + restaurant.id() + "\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field", org.hamcrest.Matchers.hasItem(field)));

        assertThat(ordersOf(customer)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM idempotency_keys WHERE customer_id = :id")
                .param("id", customer.id()).query(Integer.class).single()).isZero();
    }
}
