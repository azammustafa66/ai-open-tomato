package com.tomato.live.order;

import jakarta.validation.constraints.NotNull;

/** Body of POST /api/orders/{id}/status. CANCELLED is how every role cancels. */
record StatusChangeRequest(@NotNull OrderStatus status) {
}
