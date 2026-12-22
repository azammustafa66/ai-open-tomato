package com.tomato.live.dispatch.controller;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.dispatch.dto.AcceptedOffer;
import com.tomato.live.dispatch.dto.RiderOffers;
import com.tomato.live.dispatch.service.OfferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Offers", description = "Delivery offers made to riders by the dispatch workers")
@RequiredArgsConstructor
class OfferController {

    static final String FORBIDDEN = "FORBIDDEN";
    static final String NOT_YOUR_RIDER = "You can only see and accept your own offers";

    private final OfferService service;

    @GetMapping("/api/riders/{id}/offers")
    @PreAuthorize("hasRole('RIDER')")
    @Operation(summary = "The rider's offers that can still be accepted (RIDER, own id only)",
            description = "Body {\"offers\":[{\"offer_id\",\"order_id\"}]}, oldest first. Expired, accepted and "
                    + "cancelled offers are not listed. Another rider's id is 403 FORBIDDEN.")
    RiderOffers list(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        requireSelf(actor, id);
        return service.pending(id);
    }

    @PostMapping("/api/riders/{id}/offers/{offerId}/accept")
    @PreAuthorize("hasRole('RIDER')")
    @Operation(summary = "Accept an offer and take the order (RIDER, own id only)",
            description = "200 assigns the order to the rider. An offer that expired (OFFER_TTL_SECONDS, default "
                    + "30, by the database clock), was already accepted or was cancelled is 409 OFFER_NOT_PENDING. "
                    + "An offer this rider was not made is 404 OFFER_NOT_FOUND.")
    AcceptedOffer accept(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @PathVariable UUID offerId) {
        requireSelf(actor, id);
        return service.accept(id, offerId);
    }

    private static void requireSelf(CurrentActor actor, UUID riderId) {
        if (!riderId.equals(actor.actorId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, FORBIDDEN, NOT_YOUR_RIDER);
        }
    }
}
