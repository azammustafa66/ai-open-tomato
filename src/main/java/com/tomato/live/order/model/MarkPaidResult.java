package com.tomato.live.order.model;

import com.tomato.live.order.service.OrderPayments;
import org.springframework.modulith.NamedInterface;

/** What {@link OrderPayments#markPaid} did with a payment for an order. */
@NamedInterface("api")
public enum MarkPaidResult {
    /** The order moved from payment PENDING to PAID. */
    PAID,
    /** No order has that id. */
    UNKNOWN_ORDER,
    /** The order was already PAID; nothing changed. */
    ALREADY_PAID,
    /** The order is CANCELLED; it is never marked paid. */
    ORDER_CANCELLED,
    /** The amount differs from the order total; the order stays unpaid. */
    AMOUNT_MISMATCH
}
