package com.tomato.live.dispatch.dto;

import java.util.UUID;

/** 200 body of an accept: the offer is now ACCEPTED and its order is the rider's. */
public record AcceptedOffer(UUID offerId, UUID orderId, String state) {

    public static AcceptedOffer of(UUID offerId, UUID orderId) {
        return new AcceptedOffer(offerId, orderId, "ACCEPTED");
    }
}
