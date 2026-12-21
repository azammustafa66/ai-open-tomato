package com.tomato.live.order;

/** Set to PAID by the payment webhook (Phase 4); a restaurant may only accept a PAID order. */
public enum PaymentStatus {
    PENDING,
    PAID
}
