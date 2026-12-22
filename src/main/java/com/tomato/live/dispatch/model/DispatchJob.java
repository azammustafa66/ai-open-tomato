package com.tomato.live.dispatch.model;

import java.util.UUID;

/** A claimed row of {@code dispatch_jobs}. {@code offerId} is set only for OFFER_TIMEOUT. */
public record DispatchJob(long id, Kind kind, UUID orderId, UUID offerId) {

    public enum Kind { DISPATCH, OFFER_TIMEOUT }
}
