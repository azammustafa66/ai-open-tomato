package com.tomato.live.order;

import java.time.Instant;
import java.util.UUID;

/** An active order whose stored delay reason is not ON_TIME. */
public record LateOrder(UUID id, OrderStatus status, String delayReason, Instant classifiedAt) {}
