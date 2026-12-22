package com.tomato.live.tracking.stream;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.model.OrderStatus;
import java.time.Instant;
import java.util.UUID;

/** The SSE payloads (serialized snake_case) and the pub/sub envelope that carries them between instances. */
public final class TrackingEvents {

    public static final String SNAPSHOT = "snapshot";
    public static final String STATUS = "status";
    public static final String LOCATION = "location";

    private TrackingEvents() {}

    public record Position(double lat, double lng) {
        public static Position of(GeoPoint point) {
            return point == null ? null : new Position(point.lat(), point.lng());
        }
    }

    /** First frame of every stream. {@code rider} and {@code etaSeconds} may be null. */
    public record SnapshotEvent(UUID orderId, OrderStatus status, UUID riderId, Position rider, Long etaSeconds,
            Instant at) {}

    /** A status change; an assignment is READY → READY with {@code riderId} set. */
    public record StatusEvent(UUID orderId, OrderStatus status, OrderStatus previousStatus, UUID riderId, Instant at) {}

    /** A rider ping for an active order. */
    public record LocationEvent(UUID orderId, UUID riderId, double lat, double lng, Long etaSeconds, Instant at) {}

    /** {@code {"event": ..., "data": {...}}} on channel {@code order:{id}}. */
    public record Envelope(String event, Object data) {}
}
