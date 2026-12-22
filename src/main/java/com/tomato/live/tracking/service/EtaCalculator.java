package com.tomato.live.tracking.service;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.tracking.config.TrackingProperties;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Haversine distance over {@code AVG_SPEED_KMH} plus a fixed buffer, rounded up to whole seconds. Before pickup
 * the route is rider → restaurant → customer, after pickup rider → customer. With no rider yet the ride to the
 * restaurant is estimated as a flat ten minutes. Empty when there is nothing sensible to show: a pickup order
 * (no delivery point), an assigned rider with no known position, or a finished order.
 */
@Component
public class EtaCalculator {

    static final long BUFFER_SECONDS = 60;
    static final long NO_RIDER_SECONDS = 600;
    private static final double METERS_PER_KM = 1_000;
    private static final double SECONDS_PER_HOUR = 3_600;

    private final double metersPerSecond;

    EtaCalculator(TrackingProperties properties) {
        this.metersPerSecond = properties.avgSpeedKmh() * METERS_PER_KM / SECONDS_PER_HOUR;
    }

    public OptionalLong etaSeconds(OrderStatus status, UUID riderId, GeoPoint riderAt, GeoPoint restaurant,
            GeoPoint delivery) {
        if (isFinished(status) || delivery == null || restaurant == null) {
            return OptionalLong.empty();
        }
        if (riderId == null) {
            return seconds(NO_RIDER_SECONDS + travel(restaurant.distanceMeters(delivery)));
        }
        if (riderAt == null) {
            return OptionalLong.empty();
        }
        double meters = status == OrderStatus.PICKED_UP
                ? riderAt.distanceMeters(delivery)
                : riderAt.distanceMeters(restaurant) + restaurant.distanceMeters(delivery);
        return seconds(travel(meters));
    }

    public static boolean isFinished(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    private double travel(double meters) {
        return meters / metersPerSecond;
    }

    private static OptionalLong seconds(double travelSeconds) {
        return OptionalLong.of((long) Math.ceil(travelSeconds + BUFFER_SECONDS));
    }
}
