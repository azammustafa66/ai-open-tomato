package com.tomato.live.tracking.controller;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.tracking.service.TrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@Tag(name = "Tracking", description = "Live order tracking over Server-Sent Events")
@RequiredArgsConstructor
class TrackingController {

    private final TrackingService service;

    @GetMapping(value = "/api/orders/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')")
    @Operation(summary = "Track an order live (SSE)", description = """
            Open to the order's customer and admins; anyone else gets 404 ORDER_NOT_FOUND, no token 401. \
            Errors before the stream opens are problem+json. Events (JSON, snake_case, `at` ISO-8601):
            - `snapshot` (first): `{order_id, status, rider_id|null, rider: {lat, lng}|null, eta_seconds|null, at}`
            - `status`: `{order_id, status, previous_status, rider_id|null, at}`; a rider assignment is \
            READY → READY with `rider_id` set
            - `location`: `{order_id, rider_id, lat, lng, eta_seconds|null, at}`

            A `:heartbeat` comment every 15 s keeps the connection open. The stream ends after the DELIVERED or \
            CANCELLED `status` event (or right after the snapshot if the order is already finished). There is no \
            resume: reconnect for a fresh snapshot. ETA: haversine at AVG_SPEED_KMH + 60 s; before a rider is \
            assigned, 10 min + restaurant → customer + 60 s; null for a pickup order or an unknown rider position.""")
    SseEmitter track(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        return service.open(actor, id);
    }
}
