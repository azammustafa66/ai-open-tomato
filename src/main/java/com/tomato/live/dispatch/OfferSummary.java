package com.tomato.live.dispatch;

import java.util.UUID;

/** One entry of GET /api/riders/{id}/offers: {@code {"offer_id", "order_id"}}. */
record OfferSummary(UUID offerId, UUID orderId) {
}
