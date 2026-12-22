package com.tomato.live.order.dto;

import com.tomato.live.order.model.OrderStatus;
import jakarta.validation.constraints.NotNull;

/** Body of POST /api/orders/{id}/status. CANCELLED is how every role cancels. */
public record StatusChangeRequest(@NotNull OrderStatus status) {
}
