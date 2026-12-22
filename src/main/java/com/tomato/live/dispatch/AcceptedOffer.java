package com.tomato.live.dispatch;

import java.util.UUID;

/** 200 body of an accept: the offer is now ACCEPTED and its order is the rider's. */
record AcceptedOffer(UUID offerId, UUID orderId, String state) {

    static AcceptedOffer of(UUID offerId, UUID orderId) {
        return new AcceptedOffer(offerId, orderId, "ACCEPTED");
    }
}
