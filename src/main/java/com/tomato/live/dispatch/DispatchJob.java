package com.tomato.live.dispatch;

import java.util.UUID;

/** A claimed row of {@code dispatch_jobs}. {@code offerId} is set only for OFFER_TIMEOUT. */
record DispatchJob(long id, Kind kind, UUID orderId, UUID offerId) {

    enum Kind { DISPATCH, OFFER_TIMEOUT }
}
