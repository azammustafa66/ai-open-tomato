package com.tomato.live.order.model;

import org.springframework.modulith.NamedInterface;

/** Set to PAID by the payment webhook (Phase 4); a restaurant may only accept a PAID order. */
@NamedInterface("api")
public enum PaymentStatus {
    PENDING,
    PAID
}
