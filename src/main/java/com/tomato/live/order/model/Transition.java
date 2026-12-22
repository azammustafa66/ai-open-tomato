package com.tomato.live.order.model;

/**
 * A legal status change for one role, with the extra guards its compare-and-set UPDATE must carry:
 * {@code party} pins the column that must equal the caller's actor id, {@code requiresPayment} adds
 * {@code payment_status = 'PAID'}.
 */
public record Transition(OrderStatus from, OrderStatus to, Party party, boolean requiresPayment) {

    /** Which order column the caller must own for the UPDATE to match; NONE for admins. */
    public enum Party {
        CUSTOMER,
        RESTAURANT,
        RIDER,
        NONE
    }
}
