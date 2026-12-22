package com.tomato.live.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.event.OrderReady;
import com.tomato.live.order.event.OrderStatusChanged;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** POST /api/orders/{id}/status: the lifecycle, role-scoped cancel, ownership and compare-and-set races. */
@IntegrationTest
@RecordApplicationEvents
class OrderTransitionIT {

    private static final int RACERS = 10;
    private static final Set<String> LEGAL_EDGES = Set.of(
            "PLACED>ACCEPTED", "ACCEPTED>READY", "READY>PICKED_UP", "PICKED_UP>DELIVERED",
            "PLACED>CANCELLED", "ACCEPTED>CANCELLED", "READY>CANCELLED");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;
    @Autowired ApplicationEvents events;

    private OrderWorld world;
    private Actor customer;
    private Actor restaurant;
    private Actor rider;
    private Actor admin;

    @BeforeEach
    void setUp() {
        world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
        customer = world.customer();
        restaurant = world.restaurant();
        rider = world.rider();
        admin = world.admin();
    }

    private ResultActions move(Actor actor, UUID orderId, String to) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", orderId)
                .header(HttpHeaders.AUTHORIZATION, actor.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"%s\"}".formatted(to)));
    }

    private UUID order(OrderStatus status, String payment) {
        return world.insertOrder(customer, restaurant, rider, status, payment);
    }

    @Test
    void fullLifecycleByTheRightParties() throws Exception {
        UUID id = world.insertOrder(customer, restaurant, null, OrderStatus.PLACED, "PAID");

        move(restaurant, id, "ACCEPTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.total").value(10.0));
        move(restaurant, id, "READY").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        jdbc.sql("UPDATE orders SET rider_id = :rider WHERE id = :id").param("rider", rider.id()).param("id", id).update();
        move(rider, id, "PICKED_UP").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PICKED_UP"))
                .andExpect(jsonPath("$.rider_id").value(rider.id().toString()));
        move(rider, id, "DELIVERED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELIVERED"));

        assertThat(world.versionOf(id)).isEqualTo(4);
        assertThat(jdbc.sql("SELECT ready_at IS NOT NULL FROM orders WHERE id = :id").param("id", id)
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT from_status || '>' || to_status || ':' || actor_role || ':' || actor_id "
                        + "FROM order_events WHERE order_id = :id ORDER BY id")
                .param("id", id).query(String.class).list())
                .containsExactly(
                        "PLACED>ACCEPTED:RESTAURANT:" + restaurant.id(),
                        "ACCEPTED>READY:RESTAURANT:" + restaurant.id(),
                        "READY>PICKED_UP:RIDER:" + rider.id(),
                        "PICKED_UP>DELIVERED:RIDER:" + rider.id());
    }

    @Test
    void readyPublishesOrderReadyAndEveryMovePublishesStatusChanged() throws Exception {
        UUID id = order(OrderStatus.ACCEPTED, "PAID");

        move(restaurant, id, "READY").andExpect(status().isOk());

        assertThat(events.stream(OrderReady.class))
                .singleElement()
                .satisfies(e -> {
                    assertThat(e.orderId()).isEqualTo(id);
                    assertThat(e.restaurantId()).isEqualTo(restaurant.id());
                    assertThat(e.readyAt()).isNotNull();
                });
        assertThat(events.stream(OrderStatusChanged.class))
                .singleElement()
                .satisfies(e -> {
                    assertThat(e.orderId()).isEqualTo(id);
                    assertThat(e.from()).isEqualTo(OrderStatus.ACCEPTED);
                    assertThat(e.to()).isEqualTo(OrderStatus.READY);
                });
    }

    @Test
    void acceptingAnUnpaidOrderIsRejected() throws Exception {
        UUID id = order(OrderStatus.PLACED, "PENDING");

        move(restaurant, id, "ACCEPTED")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_PENDING"));

        assertThat(world.statusOf(id)).isEqualTo("PLACED");
    }

    static Stream<Arguments> illegalPairs() {
        return Arrays.stream(OrderStatus.values()).flatMap(from -> Arrays.stream(OrderStatus.values())
                .filter(to -> !LEGAL_EDGES.contains(from + ">" + to))
                .map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("illegalPairs")
    void everyIllegalTransitionIsAConflictForEveryParty(OrderStatus from, OrderStatus to) throws Exception {
        UUID id = order(from, "PAID");

        for (Actor actor : List.of(customer, restaurant, rider, admin)) {
            move(actor, id, to.name())
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ILLEGAL_TRANSITION"));
        }

        assertThat(world.statusOf(id)).isEqualTo(from.name());
        assertThat(world.versionOf(id)).isZero();
        assertThat(world.eventCount(id)).isZero();
    }

    static Stream<Arguments> wrongRoleForALegalEdge() {
        return Stream.of(
                Arguments.of(OrderStatus.PLACED, "ACCEPTED", "customer"),
                Arguments.of(OrderStatus.PLACED, "ACCEPTED", "rider"),
                Arguments.of(OrderStatus.PLACED, "ACCEPTED", "admin"),
                Arguments.of(OrderStatus.ACCEPTED, "READY", "customer"),
                Arguments.of(OrderStatus.ACCEPTED, "READY", "rider"),
                Arguments.of(OrderStatus.READY, "PICKED_UP", "restaurant"),
                Arguments.of(OrderStatus.READY, "PICKED_UP", "customer"),
                Arguments.of(OrderStatus.PICKED_UP, "DELIVERED", "restaurant"),
                Arguments.of(OrderStatus.PICKED_UP, "DELIVERED", "admin"),
                Arguments.of(OrderStatus.READY, "CANCELLED", "rider"));
    }

    @ParameterizedTest(name = "{2}: {0} -> {1}")
    @MethodSource("wrongRoleForALegalEdge")
    void aPartyWithTheWrongRoleIsForbidden(OrderStatus from, String to, String who) throws Exception {
        UUID id = order(from, "PAID");

        move(actorNamed(who), id, to)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(world.statusOf(id)).isEqualTo(from.name());
    }

    private Actor actorNamed(String who) {
        return switch (who) {
            case "customer" -> customer;
            case "restaurant" -> restaurant;
            case "rider" -> rider;
            case "admin" -> admin;
            default -> throw new IllegalArgumentException(who);
        };
    }

    static Stream<Arguments> cancellations() {
        return Stream.of(
                Arguments.of("customer", OrderStatus.PLACED, 200),
                Arguments.of("customer", OrderStatus.ACCEPTED, 409),
                Arguments.of("customer", OrderStatus.READY, 409),
                Arguments.of("restaurant", OrderStatus.PLACED, 200),
                Arguments.of("restaurant", OrderStatus.ACCEPTED, 200),
                Arguments.of("restaurant", OrderStatus.READY, 409),
                Arguments.of("admin", OrderStatus.PLACED, 200),
                Arguments.of("admin", OrderStatus.ACCEPTED, 200),
                Arguments.of("admin", OrderStatus.READY, 200),
                Arguments.of("admin", OrderStatus.PICKED_UP, 409),
                Arguments.of("rider", OrderStatus.READY, 403),
                Arguments.of("rider", OrderStatus.PICKED_UP, 409));
    }

    @ParameterizedTest(name = "{0} cancels {1}: {2}")
    @MethodSource("cancellations")
    void cancellationIsScopedByRole(String who, OrderStatus from, int expected) throws Exception {
        UUID id = order(from, "PAID");

        move(actorNamed(who), id, "CANCELLED").andExpect(status().is(expected));

        assertThat(world.statusOf(id)).isEqualTo(expected == 200 ? "CANCELLED" : from.name());
        if (expected == 200) {
            assertThat(jdbc.sql("SELECT actor_role FROM order_events WHERE order_id = :id AND to_status = 'CANCELLED'")
                    .param("id", id).query(String.class).single()).isEqualTo(actorNamed(who).role().name());
        }
    }

    @Test
    void nonPartiesGetNotFound() throws Exception {
        UUID id = order(OrderStatus.PLACED, "PAID");
        UUID ready = order(OrderStatus.READY, "PAID");

        move(world.customer(), id, "CANCELLED").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        move(world.restaurant(), id, "ACCEPTED").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        move(world.rider(), ready, "PICKED_UP").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));

        assertThat(world.statusOf(id)).isEqualTo("PLACED");
        assertThat(world.statusOf(ready)).isEqualTo("READY");
    }

    @Test
    void unassignedRiderCannotPickUp() throws Exception {
        UUID id = world.insertOrder(customer, restaurant, null, OrderStatus.READY, "PAID");

        move(rider, id, "PICKED_UP").andExpect(status().isNotFound());
    }

    @Test
    void unknownOrderIsNotFound() throws Exception {
        move(admin, UUID.randomUUID(), "CANCELLED")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    void invalidStatusBodiesAreRejected() throws Exception {
        UUID id = order(OrderStatus.PLACED, "PAID");

        move(restaurant, id, "COOKING").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(post("/api/orders/{id}/status", id)
                        .header(HttpHeaders.AUTHORIZATION, restaurant.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("status"));
    }

    @Test
    void anonymousCallerIsUnauthorized() throws Exception {
        mvc.perform(post("/api/orders/{id}/status", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"CANCELLED\"}"))
                .andExpect(status().isUnauthorized());
    }

    private List<Integer> race(List<Callable<Integer>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<Integer>> futures = calls.stream().map(call -> pool.submit(() -> {
                start.await();
                return call.call();
            })).toList();
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        }
        return statuses;
    }

    @Test
    void parallelAcceptsLetExactlyOneWin() throws Exception {
        UUID id = order(OrderStatus.PLACED, "PAID");
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < RACERS; i++) {
            calls.add(() -> move(restaurant, id, "ACCEPTED").andReturn().getResponse().getStatus());
        }

        List<Integer> statuses = race(calls);

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(RACERS - 1);
        assertThat(world.versionOf(id)).isEqualTo(1);
        assertThat(world.eventCount(id)).isEqualTo(1);
    }

    @Test
    void cancelRacingAcceptHasExactlyOneWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID id = order(OrderStatus.PLACED, "PAID");
            List<Callable<Integer>> calls = List.of(
                    () -> move(customer, id, "CANCELLED").andReturn().getResponse().getStatus(),
                    () -> move(restaurant, id, "ACCEPTED").andReturn().getResponse().getStatus());

            List<Integer> statuses = race(calls);

            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
            assertThat(world.statusOf(id)).isEqualTo(statuses.get(0) == 200 ? "CANCELLED" : "ACCEPTED");
            assertThat(world.versionOf(id)).isEqualTo(1);
        }
    }
}
