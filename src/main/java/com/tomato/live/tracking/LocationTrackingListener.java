package com.tomato.live.tracking;

import com.tomato.live.location.RiderLocationUpdated;
import com.tomato.live.tracking.TrackingEvents.Envelope;
import com.tomato.live.tracking.TrackingEvents.LocationEvent;
import com.tomato.live.tracking.TrackingStore.Publication;
import com.tomato.live.tracking.TrackingStore.Route;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * On every ping, Redis only: SMEMBERS {@code rider:{id}:active_orders} (one round trip for an idle rider), then
 * one pipelined HGETALL of the routes and one pipelined PUBLISH of a {@code location} event per order. A failure
 * is logged and the ping still succeeds.
 */
@Component
class LocationTrackingListener {

    private static final Logger log = LoggerFactory.getLogger(LocationTrackingListener.class);

    private final TrackingStore store;
    private final EtaCalculator eta;
    private final ObjectMapper json;

    LocationTrackingListener(TrackingStore store, EtaCalculator eta, ObjectMapper json) {
        this.store = store;
        this.eta = eta;
        this.json = json;
    }

    @EventListener
    void onLocation(RiderLocationUpdated event) {
        try {
            List<UUID> orderIds = store.activeOrders(event.riderId());
            if (orderIds.isEmpty()) {
                return;
            }
            List<Route> routes = store.routes(orderIds).stream()
                    .filter(route -> route.riderId().equals(event.riderId()))
                    .toList();
            forgetStale(event.riderId(), orderIds, routes);
            store.publishAll(routes.stream().map(route -> publication(route, event)).toList());
        } catch (RuntimeException e) {
            log.warn("Location fan-out for rider {} failed", event.riderId(), e);
        }
    }

    /** Active-set members with no (or someone else's) track hash were missed by a failed untrack: drop them. */
    private void forgetStale(UUID riderId, List<UUID> orderIds, List<Route> routes) {
        Set<UUID> live = routes.stream().map(Route::orderId).collect(Collectors.toSet());
        List<UUID> stale = orderIds.stream().filter(id -> !live.contains(id)).toList();
        if (!stale.isEmpty()) {
            store.forget(riderId, stale);
        }
    }

    private Publication publication(Route route, RiderLocationUpdated event) {
        OptionalLong seconds = eta.etaSeconds(route.status(), route.riderId(), event.point(), route.restaurant(),
                route.delivery());
        LocationEvent location = new LocationEvent(route.orderId(), event.riderId(), event.point().lat(),
                event.point().lng(), seconds.isPresent() ? seconds.getAsLong() : null, event.at());
        return new Publication(route.orderId(),
                json.writeValueAsString(new Envelope(TrackingEvents.LOCATION, location)), location.etaSeconds());
    }
}
