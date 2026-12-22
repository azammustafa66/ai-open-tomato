package com.tomato.live.dispatch;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.dispatch.service.DispatchWorker;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** G1: dispatch races, with the invariants read back from the database. */
@IntegrationTest
class DispatchRaceIT {

    private static final int ORDERS = 50;
    private static final int RIDERS = 20;
    private static final int RIDER_CAPACITY = 3;
    private static final int WORKERS = 8;
    private static final int ACCEPTS = 100;
    private static final int MAX_ROUNDS = 10;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;
    @Autowired RiderLocationStore locations;
    @Autowired Clock clock;
    @Autowired DispatchWorker worker;

    private DispatchWorld world;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM dispatch_jobs").update();
        world = new DispatchWorld(new OrderWorld(jdbc, users, restaurants, riders, jwt), jdbc, locations, clock, mvc);
    }

    @Test
    void fiftyOrdersTwentyRidersEightWorkersNeverDoubleAssignOrOverload() throws Exception {
        List<Actor> fleet = new ArrayList<>();
        for (int i = 0; i < RIDERS; i++) {
            fleet.add(world.onlineRider(50 + 40.0 * i, RIDER_CAPACITY));
        }
        Map<UUID, Actor> byId = fleet.stream().collect(Collectors.toMap(Actor::id, Function.identity()));
        List<UUID> orders = new ArrayList<>();
        for (int i = 0; i < ORDERS; i++) {
            orders.add(world.readyOrder());
        }

        for (int round = 0; round < MAX_ROUNDS && unassigned(orders) > 0; round++) {
            race(nCopies(WORKERS, () -> {
                int claimed = 0;
                for (int ran = worker.runOnce(); ran > 0; ran = worker.runOnce()) {
                    claimed += ran;
                }
                return claimed;
            }));
            assertInvariants(orders);
            List<Callable<Integer>> accepts = new ArrayList<>();
            for (UUID order : orders) {
                world.pendingOffer(order).ifPresent(offer ->
                        accepts.add(() -> world.acceptStatus(byId.get(world.offerRider(offer)), offer)));
            }
            if (!accepts.isEmpty()) {
                assertThat(race(accepts)).containsOnly(200);
            }
            assertInvariants(orders);
            orders.forEach(world::dueNow);
        }

        assertThat(unassigned(orders)).isZero();
        assertInvariants(orders);
        assertThat(fleet.stream().mapToInt(world::load).sum()).isEqualTo(ORDERS);
    }

    @Test
    void hundredConcurrentAcceptsOfOneOfferLetExactlyOneWin() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        worker.runOnce();
        UUID offer = world.pendingOfferOrFail(order);

        List<Integer> statuses = race(nCopies(ACCEPTS, () -> world.acceptStatus(rider, offer)));

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(ACCEPTS - 1);
        assertThat(world.riderOf(order)).isEqualTo(rider.id());
        assertThat(world.riderAssignedEvents(order)).isEqualTo(1);
        assertThat(world.load(rider)).isEqualTo(1);
    }

    @RepeatedTest(10)
    void acceptRacingACancelLeavesTheOrderConsistentAndTheRiderFree() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        worker.runOnce();
        UUID offer = world.pendingOfferOrFail(order);

        List<Integer> statuses = race(List.of(
                () -> world.acceptStatus(rider, offer),
                () -> world.move(world.admin, order, "CANCELLED").andReturn().getResponse().getStatus()));

        assertThat(statuses.get(1)).isEqualTo(200);
        assertThat(statuses.get(0)).isIn(200, 409);
        assertThat(world.statusOf(order)).isEqualTo("CANCELLED");
        assertThat(world.offerState(offer)).isIn("ACCEPTED", "CANCELLED");
        assertThat(world.load(rider)).isZero();
        assertThat(world.jobs(order, "DISPATCH") + world.jobs(order, "OFFER_TIMEOUT")).isZero();
        assertThat(world.riderAssignedEvents(order)).isEqualTo(statuses.get(0) == 200 ? 1 : 0);
    }

    @RepeatedTest(10)
    void acceptRacingTheTimeoutHasOneOutcome() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        worker.runOnce();
        UUID offer = world.pendingOfferOrFail(order);
        jdbc.sql("UPDATE dispatch_jobs SET run_at = now() - interval '1 second' WHERE offer_id = :id")
                .param("id", offer).update();
        jdbc.sql("UPDATE offers SET expires_at = now() + interval '50 milliseconds' WHERE id = :id")
                .param("id", offer).update();
        Thread.sleep(40);

        List<Integer> statuses = race(List.of(() -> world.acceptStatus(rider, offer), worker::runOnce));

        String state = world.offerState(offer);
        if (statuses.get(0) == 200) {
            assertThat(state).isEqualTo("ACCEPTED");
            assertThat(world.riderOf(order)).isEqualTo(rider.id());
            assertThat(world.load(rider)).isEqualTo(1);
        } else {
            assertThat(statuses.get(0)).isEqualTo(409);
            assertThat(state).isIn("PENDING", "EXPIRED");
            assertThat(world.riderOf(order)).isNull();
        }
    }

    private int unassigned(List<UUID> orders) {
        return jdbc.sql("SELECT count(*) FROM orders WHERE id IN (:ids) AND rider_id IS NULL")
                .param("ids", orders).query(Integer.class).single();
    }

    /** I1: no order has two riders; I2: no rider over capacity, and load equals its open offers. */
    private void assertInvariants(List<UUID> orders) {
        assertThat(jdbc.sql("""
                SELECT count(*) FROM (
                    SELECT order_id FROM offers WHERE order_id IN (:ids) AND state IN ('PENDING', 'ACCEPTED')
                    GROUP BY order_id HAVING count(*) > 1) twice""")
                .param("ids", orders).query(Integer.class).single()).as("orders with two live offers").isZero();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM orders o JOIN offers f ON f.order_id = o.id AND f.state = 'ACCEPTED'
                WHERE o.id IN (:ids) AND o.rider_id IS DISTINCT FROM f.rider_id""")
                .param("ids", orders).query(Integer.class).single()).as("assigned rider differs from accepted").isZero();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM orders o WHERE o.id IN (:ids) AND o.rider_id IS NOT NULL
                AND NOT EXISTS (SELECT 1 FROM offers f WHERE f.order_id = o.id AND f.state = 'ACCEPTED')""")
                .param("ids", orders).query(Integer.class).single()).as("assigned without an accepted offer").isZero();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM riders r
                WHERE r.id IN (SELECT rider_id FROM offers WHERE order_id IN (:ids))
                AND (r.load > r.capacity OR r.load <> (SELECT count(*) FROM offers f
                        WHERE f.rider_id = r.id AND f.state IN ('PENDING', 'ACCEPTED')))""")
                .param("ids", orders).query(Integer.class).single()).as("riders over capacity or miscounted").isZero();
    }

    private static <T> List<Callable<T>> nCopies(int n, Callable<T> call) {
        return java.util.Collections.nCopies(n, call);
    }

    private static <T> List<T> race(List<Callable<T>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<T> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> futures = calls.stream().map(call -> pool.submit(() -> {
                start.await();
                return call.call();
            })).toList();
            start.countDown();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
        }
        return results;
    }
}
