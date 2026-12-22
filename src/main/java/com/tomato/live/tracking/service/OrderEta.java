package com.tomato.live.tracking.service;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.tracking.repository.TrackingStore;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * The tracking module's ETA API: the current estimate for an order (from the rider's last known position) and
 * the estimates of its last few pings, kept in Redis by {@link TrackingStore}.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class OrderEta {

    private final RiderLocationStore locations;
    private final EtaCalculator eta;
    private final TrackingStore store;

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
