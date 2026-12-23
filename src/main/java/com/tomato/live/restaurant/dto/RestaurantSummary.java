package com.tomato.live.restaurant.dto;

import com.tomato.live.common.model.GeoPoint;
import java.util.UUID;

/**
 * One row of the restaurant list. {@code distanceKm} is how far the restaurant is from the point the caller
 * searched around, or null when the caller gave no point.
 */
public record RestaurantSummary(UUID id, String name, GeoPoint location, Double distanceKm) {}
