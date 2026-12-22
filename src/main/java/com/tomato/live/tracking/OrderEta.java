package com.tomato.live.tracking;

import com.tomato.live.common.GeoPoint;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.order.TrackedOrder;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The tracking module's ETA API: the current estimate for an order (from the rider's last known position) and
 * the estimates of its last few pings, kept in Redis by {@link TrackingStore}.
 */
@Service
public class OrderEta {

    private final RiderLocationStore locations;
    private final EtaCalculator eta;
    private final TrackingStore store;

    OrderEta(RiderLocationStore locations, EtaCalculator eta, TrackingStore store) {
        this.locations = locations;
        this.eta = eta;
        this.store = store;
    }

    /** Empty for a finished order, a pickup order, or an assigned rider with no known position. */
    public OptionalLong etaSeconds(TrackedOrder order) {
        return estimate(order, riderAt(order));
    }

    /** The ETA of each of the order's last pings, oldest first; empty once the order is finished. */
    public List<Long> recentEtaSeconds(UUID orderId) {
        return store.etaHistory(orderId);
    }

    /** Where the rider is, while the order is live. A finished order's rider is serving someone else now. */
    GeoPoint riderAt(TrackedOrder order) {
        boolean live = order.riderId() != null && !EtaCalculator.isFinished(order.status());
        return live ? locations.positionOf(order.riderId()).orElse(null) : null;
    }

    OptionalLong estimate(TrackedOrder order, GeoPoint riderAt) {
        return eta.etaSeconds(order.status(), order.riderId(), riderAt, order.restaurant(), order.delivery());
    }
}
