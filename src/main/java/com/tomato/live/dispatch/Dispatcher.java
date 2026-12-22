package com.tomato.live.dispatch;

import com.tomato.live.common.GeoPoint;
import com.tomato.live.location.NearbyRider;
import com.tomato.live.location.NearbyRiders;
import com.tomato.live.order.OrderAssignment;
import com.tomato.live.restaurant.RestaurantDirectory;
import com.tomato.live.rider.RiderCapacity;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs one DISPATCH job: offers the order to the nearest online rider with a free slot who has not had it yet.
 * Each candidate is tried in its own transaction (offer, then the rider's slot, then the job swap); a candidate
 * who filled up meanwhile rolls back and the next one is tried. With nobody left the job is retried later.
 */
@Component
class Dispatcher {

    static final int CANDIDATES = 20;
    static final Duration RETRY_DELAY = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private enum Attempt { OFFERED, RIDER_FULL, ORDER_TAKEN }

    private final OrderAssignment orders;
    private final RestaurantDirectory restaurants;
    private final NearbyRiders nearby;
    private final RiderCapacity capacity;
    private final Offers offers;
    private final DispatchJobs jobs;
    private final DispatchProperties properties;
    private final TransactionTemplate transactions;

    Dispatcher(OrderAssignment orders, RestaurantDirectory restaurants, NearbyRiders nearby, RiderCapacity capacity,
            Offers offers, DispatchJobs jobs, DispatchProperties properties, TransactionTemplate transactions) {
        this.orders = orders;
        this.restaurants = restaurants;
        this.nearby = nearby;
        this.capacity = capacity;
        this.offers = offers;
        this.jobs = jobs;
        this.properties = properties;
        this.transactions = transactions;
    }

    void run(DispatchJob job) {
        Optional<GeoPoint> pickup = orders.dispatchableRestaurant(job.orderId()).flatMap(restaurants::location);
        if (pickup.isEmpty()) {
            jobs.delete(job.id());
            return;
        }
        for (UUID riderId : candidates(job.orderId(), pickup.get())) {
            Attempt attempt = transactions.execute(status -> offer(job, riderId, status));
            if (attempt == Attempt.ORDER_TAKEN) {
                jobs.delete(job.id());
                return;
            }
            if (attempt == Attempt.OFFERED) {
                return;
            }
        }
        jobs.retryIn(job.id(), RETRY_DELAY);
    }

    /** Online riders in range, nearest first, with a free slot and no earlier offer of this order. */
    private List<UUID> candidates(UUID orderId, GeoPoint pickup) {
        List<UUID> inRange = nearby.within(pickup, properties.radiusMeters(), CANDIDATES).stream()
                .map(NearbyRider::riderId)
                .toList();
        Set<UUID> spare = capacity.withSpareCapacity(inRange);
        Set<UUID> alreadyOffered = offers.ridersAlreadyOffered(orderId, inRange);
        return inRange.stream().filter(spare::contains).filter(id -> !alreadyOffered.contains(id)).toList();
    }

    /** Lock order: order (share) -> offer -> rider -> jobs, the same as every other offer flow. */
    private Attempt offer(DispatchJob job, UUID riderId, TransactionStatus status) {
        UUID offerId = UUID.randomUUID();
        if (!offers.insertPending(offerId, job.orderId(), riderId, properties.offerTtlSeconds())) {
            return Attempt.ORDER_TAKEN;
        }
        if (!capacity.reserve(riderId)) {
            status.setRollbackOnly();
            return Attempt.RIDER_FULL;
        }
        if (!jobs.enqueueTimeout(job.orderId(), offerId)) {
            throw new IllegalStateException("Timeout job not created for offer " + offerId);
        }
        jobs.delete(job.id());
        log.debug("Offered order {} to rider {} (offer {})", job.orderId(), riderId, offerId);
        return Attempt.OFFERED;
    }
}
