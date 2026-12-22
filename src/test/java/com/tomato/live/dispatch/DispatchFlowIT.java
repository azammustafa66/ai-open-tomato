package com.tomato.live.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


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
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/** One order at a time through the dispatch queue, driven by explicit worker runs (background workers are off). */
@IntegrationTest
class DispatchFlowIT {

    private static final double OUT_OF_RANGE_METERS = 6_000;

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

    private void drain() {
        while (worker.runOnce() > 0) {
            // keep claiming until nothing is due
        }
    }

    @Test
    void readyEnqueuesExactlyOneDispatchJob() throws Exception {
        UUID order = world.readyOrder();

        assertThat(world.jobs(order, "DISPATCH")).isEqualTo(1);
        assertThat(world.pendingOffer(order)).isEmpty();
    }

    @Test
    void workerOffersTheNearestRiderAndSwapsTheJobForATimeout() throws Exception {
        Actor near = world.onlineRider(100);
        Actor far = world.onlineRider(300);
        UUID order = world.readyOrder();

        drain();

        UUID offer = world.pendingOfferOrFail(order);
        assertThat(world.offerRider(offer)).isEqualTo(near.id());
        assertThat(world.load(near)).isEqualTo(1);
        assertThat(world.load(far)).isZero();
        assertThat(world.jobs(order, "DISPATCH")).isZero();
        assertThat(world.jobs(order, "OFFER_TIMEOUT")).isEqualTo(1);
        assertThat(world.riderOf(order)).isNull();
        double ttlSeconds = jdbc.sql("SELECT extract(epoch FROM expires_at - created_at) FROM offers WHERE id = :id")
                .param("id", offer).query(Double.class).single();
        assertThat(ttlSeconds).isEqualTo(30.0);
    }

    @Test
    void offersListHasExactlyTheSpecShape() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);

        world.offers(rider)
                .andExpect(status().isOk())
                .andExpect(content().json(String.format(Locale.ROOT,
                        "{\"offers\":[{\"offer_id\":\"%s\",\"order_id\":\"%s\"}]}", offer, order),
                        JsonCompareMode.STRICT));
    }

    @Test
    void offersListIsEmptyForAnIdleRider() throws Exception {
        Actor rider = world.onlineRider(50);

        world.offers(rider).andExpect(status().isOk())
                .andExpect(content().json("{\"offers\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void offersListIsOwnRiderOnly() throws Exception {
        Actor rider = world.onlineRider(50);
        Actor other = world.onlineRider(60);

        mvc.perform(get("/api/riders/{id}/offers", rider.id()).header(HttpHeaders.AUTHORIZATION, other.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/riders/{id}/offers", rider.id()).header(HttpHeaders.AUTHORIZATION, world.customer.bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/riders/{id}/offers", rider.id()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptAssignsTheRider() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);

        world.accept(rider, offer)
                .andExpect(status().isOk())
                .andExpect(content().json(String.format(Locale.ROOT,
                        "{\"offer_id\":\"%s\",\"order_id\":\"%s\",\"state\":\"ACCEPTED\"}", offer, order),
                        JsonCompareMode.STRICT));

        assertThat(world.riderOf(order)).isEqualTo(rider.id());
        assertThat(world.statusOf(order)).isEqualTo("READY");
        assertThat(world.offerState(offer)).isEqualTo("ACCEPTED");
        assertThat(world.load(rider)).isEqualTo(1);
        assertThat(world.jobs(order, "OFFER_TIMEOUT")).isZero();
        assertThat(world.riderAssignedEvents(order)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT assigned_at IS NOT NULL FROM orders WHERE id = :id").param("id", order)
                .query(Boolean.class).single()).isTrue();
        world.offers(rider).andExpect(content().json("{\"offers\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void duplicateAcceptIsConflict() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);
        world.accept(rider, offer).andExpect(status().isOk());

        world.accept(rider, offer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_PENDING"));
        assertThat(world.riderAssignedEvents(order)).isEqualTo(1);
        assertThat(world.load(rider)).isEqualTo(1);
    }

    @Test
    void acceptingAnOfferTheRiderDoesNotHaveIsNotFound() throws Exception {
        Actor rider = world.onlineRider(50);
        Actor other = world.onlineRider(60);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);

        world.accept(other, offer)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));
        world.accept(rider, UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));
        assertThat(world.offerState(offer)).isEqualTo("PENDING");
    }

    @Test
    void acceptIsOwnRiderAndRiderRoleOnly() throws Exception {
        Actor rider = world.onlineRider(50);
        Actor other = world.onlineRider(60);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);
        String path = "/api/riders/{id}/offers/{offerId}/accept";

        mvc.perform(post(path, rider.id(), offer).header(HttpHeaders.AUTHORIZATION, other.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(path, rider.id(), offer).header(HttpHeaders.AUTHORIZATION, world.admin.bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(post(path, rider.id(), offer))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", rider.id(), "not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, rider.bearer())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        assertThat(world.offerState(offer)).isEqualTo("PENDING");
    }

    @Test
    void acceptAfterExpiryIsConflictEvenBeforeTheTimeoutRuns() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);
        world.expire(offer);

        world.accept(rider, offer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_PENDING"));
        assertThat(world.riderOf(order)).isNull();
        world.offers(rider).andExpect(content().json("{\"offers\":[]}", JsonCompareMode.STRICT));

        drain();
        assertThat(world.offerState(offer)).isEqualTo("EXPIRED");
        assertThat(world.load(rider)).isZero();
    }

    @Test
    void expiryReoffersToTheNextNearestRider() throws Exception {
        Actor near = world.onlineRider(100);
        Actor next = world.onlineRider(400);
        Actor farther = world.onlineRider(900);
        UUID order = world.readyOrder();
        drain();
        UUID first = world.pendingOfferOrFail(order);

        world.expire(first);
        drain();

        assertThat(world.offerState(first)).isEqualTo("EXPIRED");
        assertThat(world.load(near)).isZero();
        UUID second = world.pendingOfferOrFail(order);
        assertThat(world.offerRider(second)).isEqualTo(next.id());
        assertThat(world.load(next)).isEqualTo(1);
        assertThat(world.load(farther)).isZero();
        assertThat(world.jobs(order, "OFFER_TIMEOUT")).isEqualTo(1);
        assertThat(world.jobs(order, "DISPATCH")).isZero();
    }

    @Test
    void aRiderWhoLetTheOfferExpireIsNotAskedAgain() throws Exception {
        Actor only = world.onlineRider(100);
        UUID order = world.readyOrder();
        drain();
        world.expire(world.pendingOfferOrFail(order));

        drain();

        assertThat(world.pendingOffer(order)).isEmpty();
        assertThat(world.load(only)).isZero();
        assertThat(world.dispatchRescheduled(order)).isTrue();
    }

    @Test
    void timeoutOfAnOfferNotYetDueIsPutBack() throws Exception {
        world.onlineRider(100);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);
        jdbc.sql("UPDATE dispatch_jobs SET run_at = now() - interval '1 second' WHERE offer_id = :id")
                .param("id", offer).update();

        drain();

        assertThat(world.offerState(offer)).isEqualTo("PENDING");
        assertThat(jdbc.sql("""
                SELECT j.run_at = o.expires_at AND j.locked_until IS NULL
                FROM dispatch_jobs j JOIN offers o ON o.id = j.offer_id WHERE j.offer_id = :id""")
                .param("id", offer).query(Boolean.class).single()).isTrue();
    }

    @Test
    void offlineRidersGetNoOffers() throws Exception {
        Actor silent = world.onlineRider(100);
        world.seen(silent, 100, Duration.ofMinutes(2));
        UUID order = world.readyOrder();

        drain();

        assertThat(world.pendingOffer(order)).isEmpty();
        assertThat(world.load(silent)).isZero();
        assertThat(world.dispatchRescheduled(order)).isTrue();
    }

    @Test
    void aFullRiderGetsNoOffersAndTheNextOneDoes() throws Exception {
        Actor full = world.onlineRider(100, 2);
        world.fill(full);
        Actor free = world.onlineRider(500);
        UUID order = world.readyOrder();

        drain();

        assertThat(world.offerRider(world.pendingOfferOrFail(order))).isEqualTo(free.id());
        assertThat(world.load(full)).isEqualTo(2);
    }

    @Test
    void aFullRiderAloneLeavesTheOrderQueued() throws Exception {
        Actor full = world.onlineRider(100, 1);
        world.fill(full);
        UUID order = world.readyOrder();

        drain();

        assertThat(world.pendingOffer(order)).isEmpty();
        assertThat(world.load(full)).isEqualTo(1);
        assertThat(world.dispatchRescheduled(order)).isTrue();
    }

    @Test
    void noRiderInRangeReschedulesUntilARiderPings() throws Exception {
        Actor rider = world.onlineRider(OUT_OF_RANGE_METERS);
        UUID order = world.readyOrder();

        drain();
        assertThat(world.pendingOffer(order)).isEmpty();
        assertThat(world.dispatchRescheduled(order)).isTrue();
        assertThat(jdbc.sql("SELECT attempts FROM dispatch_jobs WHERE order_id = :id").param("id", order)
                .query(Integer.class).single()).isEqualTo(1);

        var nearby = world.center.destination(0, 200);
        mvc.perform(post("/api/riders/{id}/location", rider.id())
                        .header(HttpHeaders.AUTHORIZATION, rider.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format(Locale.ROOT, "{\"lat\": %s, \"lng\": %s}", nearby.lat(), nearby.lng())))
                .andExpect(status().isNoContent());
        drain();
        assertThat(world.pendingOffer(order)).isEmpty();

        world.dueNow(order);
        drain();
        assertThat(world.offerRider(world.pendingOfferOrFail(order))).isEqualTo(rider.id());
    }

    @Test
    void deliveryReleasesTheRidersCapacity() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        world.accept(rider, world.pendingOfferOrFail(order)).andExpect(status().isOk());

        world.move(rider, order, "PICKED_UP").andExpect(status().isOk());
        assertThat(world.load(rider)).isEqualTo(1);
        world.move(rider, order, "DELIVERED").andExpect(status().isOk());

        assertThat(world.load(rider)).isZero();
    }

    @Test
    void cancellingWithAPendingOfferCancelsItAndReleasesTheRider() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        UUID offer = world.pendingOfferOrFail(order);

        world.move(world.admin, order, "CANCELLED").andExpect(status().isOk());

        assertThat(world.offerState(offer)).isEqualTo("CANCELLED");
        assertThat(world.load(rider)).isZero();
        assertThat(world.jobs(order, "DISPATCH")).isZero();
        assertThat(world.jobs(order, "OFFER_TIMEOUT")).isZero();
        world.accept(rider, offer).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_PENDING"));
    }

    @Test
    void cancellingAnAssignedOrderReleasesTheRider() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        drain();
        world.accept(rider, world.pendingOfferOrFail(order)).andExpect(status().isOk());

        world.move(world.admin, order, "CANCELLED").andExpect(status().isOk());

        assertThat(world.load(rider)).isZero();
    }

    @Test
    void cancellingBeforeDispatchDropsTheQueuedJob() throws Exception {
        UUID order = world.readyOrder();

        world.move(world.admin, order, "CANCELLED").andExpect(status().isOk());

        assertThat(world.jobs(order, "DISPATCH")).isZero();
    }

    @Test
    void aJobForAnOrderNoLongerReadyIsDropped() throws Exception {
        Actor rider = world.onlineRider(50);
        UUID order = world.readyOrder();
        jdbc.sql("UPDATE orders SET status = 'CANCELLED' WHERE id = :id").param("id", order).update();

        drain();

        assertThat(world.jobs(order, "DISPATCH")).isZero();
        assertThat(world.pendingOffer(order)).isEmpty();
        assertThat(world.load(rider)).isZero();
    }
}
