package com.tomato.live.order.dto;

import com.tomato.live.order.model.OrderStatus;
import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** An active order whose stored delay reason is not ON_TIME. */
@NamedInterface("api")
public record LateOrder(UUID id, OrderStatus status, String delayReason, Instant classifiedAt) {}
