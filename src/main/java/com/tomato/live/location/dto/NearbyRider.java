package com.tomato.live.location.dto;

import com.tomato.live.location.service.NearbyRiders;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** An online rider found by {@link NearbyRiders}, with the straight-line distance to the search centre. */
@NamedInterface("api")
public record NearbyRider(UUID riderId, double distanceMeters) {}
