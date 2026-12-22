package com.tomato.live.dispatch;

import java.util.List;

/** GET /api/riders/{id}/offers: {@code {"offers": [...]}}. */
record RiderOffers(List<OfferSummary> offers) {

    RiderOffers {
        offers = List.copyOf(offers);
    }
}
