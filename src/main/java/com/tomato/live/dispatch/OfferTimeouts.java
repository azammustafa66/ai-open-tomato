package com.tomato.live.dispatch;

import com.tomato.live.rider.RiderCapacity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs one OFFER_TIMEOUT job. An offer still PENDING at its expiry becomes EXPIRED, the rider's slot is released
 * and the order goes back on the queue for the next-nearest rider. An offer already decided makes it a no-op.
 */
@Component
class OfferTimeouts {

    private final Offers offers;
    private final DispatchJobs jobs;
    private final RiderCapacity capacity;

    OfferTimeouts(Offers offers, DispatchJobs jobs, RiderCapacity capacity) {
        this.offers = offers;
        this.jobs = jobs;
        this.capacity = capacity;
    }

    /** Lock order: order -> offer -> rider -> jobs, the same as accept. */
    @Transactional
    public void run(DispatchJob job) {
        UUID offerId = job.offerId();
        offers.lockOrder(job.orderId());
        Optional<UUID> rider = offers.expire(offerId);
        if (rider.isPresent()) {
            capacity.release(rider.get());
            jobs.enqueueDispatch(job.orderId());
            jobs.delete(job.id());
            return;
        }
        if (offers.isPendingAndUnexpired(offerId)) {
            jobs.retryAtExpiry(job.id(), offerId);
            return;
        }
        jobs.delete(job.id());
    }
}
