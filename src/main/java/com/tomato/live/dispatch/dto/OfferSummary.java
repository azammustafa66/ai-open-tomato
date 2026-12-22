package com.tomato.live.dispatch.dto;

import java.util.UUID;

/** One entry of GET /api/riders/{id}/offers: {@code {"offer_id", "order_id"}}. */
public record OfferSummary(UUID offerId, UUID orderId) {
}
