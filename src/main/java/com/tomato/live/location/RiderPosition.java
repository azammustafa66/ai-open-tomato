package com.tomato.live.location;

import com.tomato.live.common.GeoPoint;
import java.util.UUID;

/** Where one rider is. */
public record RiderPosition(UUID riderId, GeoPoint point) {}
