package com.tomato.live.order;

/** Order lifecycle (SPEC.md): PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, or CANCELLED from the first three. */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED
}
