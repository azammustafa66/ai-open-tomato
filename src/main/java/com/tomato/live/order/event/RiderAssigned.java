package com.tomato.live.order.event;

import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Published inside the transaction that put {@code riderId} on the order (the order stays READY). Listeners that
 * act on the outside world should use an after-commit listener, so a rolled-back assignment is never seen.
 */
@NamedInterface("api")
public record RiderAssigned(UUID orderId, UUID riderId, Instant at) {}
