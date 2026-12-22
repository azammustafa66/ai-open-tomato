package com.tomato.live.location;

import com.tomato.live.common.GeoPoint;
import java.time.Instant;
import java.util.UUID;

/** Published after every accepted ping, once the position is in Redis. Phase 7 tracking listens for it. */
public record RiderLocationUpdated(UUID riderId, GeoPoint point, Instant at) {}
