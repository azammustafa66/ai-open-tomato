package com.tomato.live.dispatch.service;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.dispatch.dto.AcceptedOffer;
import com.tomato.live.dispatch.dto.RiderOffers;
import com.tomato.live.dispatch.repository.DispatchJobs;
import com.tomato.live.dispatch.repository.Offers;
import com.tomato.live.order.service.OrderAssignment;
import com.tomato.live.rider.service.RiderCapacity;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A rider's offers: listing them and accepting one. */
@Service
@RequiredArgsConstructor
public class OfferService {

    static final String OFFER_NOT_FOUND = "OFFER_NOT_FOUND";
    static final String OFFER_NOT_PENDING = "OFFER_NOT_PENDING";

    private final Offers offers;
    private final DispatchJobs jobs;
    private final OrderAssignment orders;
    private final RiderCapacity capacity;

    @Transactional(readOnly = true)
    public RiderOffers pending(UUID riderId) {
        return new RiderOffers(offers.pendingFor(riderId));
    }

    /**
     * Lock order: order -> offer -> (order update) -> jobs. Every flow that changes an offer locks its order
     * first, so under that lock the offer and order are stable; the offer compare-and-set still decides between
     * racing accepts, the timeout and a cancel: exactly one wins, the rest see the offer no longer PENDING (409).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public AcceptedOffer accept(UUID riderId, UUID offerId) {
        UUID orderId = offers.lockOrderOf(offerId, riderId).orElseThrow(OfferService::notFound);
        if (orders.dispatchableRestaurant(orderId).isEmpty()) {
            closeStrandedOffer(offerId, riderId);
            throw notPending();
        }
        if (!offers.accept(offerId, riderId)) {
            throw notPending();
        }
        if (!orders.assign(orderId, riderId)) {
            throw new IllegalStateException("Order " + orderId + " changed under its lock");
        }
        jobs.deleteTimeout(offerId);
        return AcceptedOffer.of(offerId, orderId);
    }

    /** A pending offer on an order that no longer wants a rider: cancel it and free the slot (commits). */
    private void closeStrandedOffer(UUID offerId, UUID riderId) {
        if (offers.cancel(offerId, "PENDING")) {
            capacity.release(riderId);
            jobs.deleteTimeout(offerId);
        }
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, OFFER_NOT_FOUND, "No such offer for this rider");
    }

    private static ApiException notPending() {
        return new ApiException(HttpStatus.CONFLICT, OFFER_NOT_PENDING, "The offer is no longer pending");
    }
}
