package com.tomato.live.location;

import java.util.UUID;

/** An online rider found by {@link NearbyRiders}, with the straight-line distance to the search centre. */
public record NearbyRider(UUID riderId, double distanceMeters) {}
