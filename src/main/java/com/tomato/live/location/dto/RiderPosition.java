package com.tomato.live.location.dto;

import com.tomato.live.common.model.GeoPoint;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Where one rider is. */
@NamedInterface("api")
public record RiderPosition(UUID riderId, GeoPoint point) {}
