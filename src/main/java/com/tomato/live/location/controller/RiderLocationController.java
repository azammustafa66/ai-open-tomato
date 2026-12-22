package com.tomato.live.location.controller;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import com.tomato.live.common.model.LatLng;
import com.tomato.live.common.util.JsonBodyReader;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.location.service.RiderLocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Rider locations", description = "High-frequency rider position pings, stored only in Redis")
@RequiredArgsConstructor
class RiderLocationController {

    static final String FORBIDDEN = "FORBIDDEN";
    static final String NOT_YOUR_RIDER = "You can only report your own location";
    static final String LAT_OUT_OF_GEO_RANGE =
            "must be between -" + RiderLocationStore.MAX_GEO_LATITUDE + " and " + RiderLocationStore.MAX_GEO_LATITUDE;

    private final RiderLocationService service;
    private final JsonBodyReader bodies;

    /** Errors in order: 401, 403 role, 403 not your id, 400 malformed body, 400 invalid coordinates. */
    @PostMapping(path = "/api/riders/{id}/location", consumes = MediaType.ALL_VALUE)
    @PreAuthorize("hasRole('RIDER')")
    @Operation(summary = "Report the rider's current position (RIDER, own id only)",
            description = "Send about every 5 s. 204 on success. Another rider's id is 403 FORBIDDEN. A rider "
                    + "silent for RIDER_OFFLINE_SECONDS (default 60) goes offline and is back with the next ping.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = LatLng.class))))
    ResponseEntity<Void> ping(
            @AuthenticationPrincipal CurrentActor actor,
            @PathVariable UUID id,
            @RequestBody(required = false) byte[] body) {
        if (!id.equals(actor.actorId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, FORBIDDEN, NOT_YOUR_RIDER);
        }
        LatLng position = bodies.read(body, LatLng.class);
        requireGeoIndexable(position);
        service.ping(id, position.toGeoPoint());
        return ResponseEntity.noContent().build();
    }

    private static void requireGeoIndexable(LatLng position) {
        if (Math.abs(position.lat()) > RiderLocationStore.MAX_GEO_LATITUDE) {
            throw ApiException.validationFailed(List.of(new FieldViolation("lat", LAT_OUT_OF_GEO_RANGE)));
        }
    }
}
