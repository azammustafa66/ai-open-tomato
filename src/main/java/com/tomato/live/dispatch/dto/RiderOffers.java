package com.tomato.live.dispatch.dto;

import java.util.List;

/** GET /api/riders/{id}/offers: {@code {"offers": [...]}}. */
public record RiderOffers(List<OfferSummary> offers) {

    public RiderOffers {
        offers = List.copyOf(offers);
    }
}
