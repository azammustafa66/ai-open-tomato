package com.tomato.live.support.model;

import com.tomato.live.support.service.DelayClassifier;

/** Why an order is late, as {@link DelayClassifier} sees it; stored as text in {@code orders.delay_reason}. */
public enum DelayReason {
    ON_TIME,
    PAYMENT_PENDING,
    KITCHEN_DELAY,
    NO_RIDER_AVAILABLE,
    RIDER_DELAYED;

    /** The late reasons, earliest cause in the order's life first. */
    public static final java.util.List<DelayReason> LATE =
            java.util.List.of(PAYMENT_PENDING, KITCHEN_DELAY, NO_RIDER_AVAILABLE, RIDER_DELAYED);
}
