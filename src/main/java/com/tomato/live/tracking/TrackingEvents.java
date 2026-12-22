package com.tomato.live.tracking;

import com.tomato.live.common.GeoPoint;
import com.tomato.live.order.OrderStatus;
import java.time.Instant;
import java.util.UUID;

/** The SSE payloads (serialized snake_case) and the pub/sub envelope that carries them between instances. */
final class TrackingEvents {

    static final String SNAPSHOT = "snapshot";
    static final String STATUS = "status";
    static final String LOCATION = "location";

    private TrackingEvents() {}

    record Position(double lat, double lng) {
        static Position of(GeoPoint point) {
            return point == null ? null : new Position(point.lat(), point.lng());
        }
    }

    /** First frame of every stream. {@code rider} and {@code etaSeconds} may be null. */
    record SnapshotEvent(UUID orderId, OrderStatus status, UUID riderId, Position rider, Long etaSeconds,
            Instant at) {}

    /** A status change; an assignment is READY → READY with {@code riderId} set. */
    record StatusEvent(UUID orderId, OrderStatus status, OrderStatus previousStatus, UUID riderId, Instant at) {}

    /** A rider ping for an active order. */
    record LocationEvent(UUID orderId, UUID riderId, double lat, double lng, Long etaSeconds, Instant at) {}

    /** {@code {"event": ..., "data": {...}}} on channel {@code order:{id}}. */
    record Envelope(String event, Object data) {}
}
