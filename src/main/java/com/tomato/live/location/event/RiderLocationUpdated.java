package com.tomato.live.location.event;

import com.tomato.live.common.model.GeoPoint;
import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Published after every accepted ping, once the position is in Redis. Phase 7 tracking listens for it. */
@NamedInterface("api")
public record RiderLocationUpdated(UUID riderId, GeoPoint point, Instant at) {}
