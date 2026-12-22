package com.tomato.live.payment;

import com.tomato.live.order.MarkPaidResult;

/** What happened to a stored webhook event; kept in payment_events.outcome. */
enum PaymentOutcome {
    APPLIED,
    AMOUNT_MISMATCH,
    UNKNOWN_ORDER,
    IGNORED_TYPE,
    ALREADY_PAID,
    ORDER_CANCELLED;

    static PaymentOutcome of(MarkPaidResult result) {
        return switch (result) {
            case PAID -> APPLIED;
            case UNKNOWN_ORDER -> UNKNOWN_ORDER;
            case ALREADY_PAID -> ALREADY_PAID;
            case ORDER_CANCELLED -> ORDER_CANCELLED;
            case AMOUNT_MISMATCH -> AMOUNT_MISMATCH;
        };
    }
}
