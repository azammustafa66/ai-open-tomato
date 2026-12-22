package com.tomato.live.order.model;

import org.springframework.modulith.NamedInterface;

/** Order lifecycle (SPEC.md): PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, or CANCELLED from the first three. */
@NamedInterface("api")
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED
}
