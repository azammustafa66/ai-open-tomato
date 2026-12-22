package com.tomato.live.common.model;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * A request-body position, {@code {"lat": .., "lng": ..}}. Bean Validation reports range errors as field
 * errors; {@link #toGeoPoint()} converts it once it is known to be valid.
 */
public record LatLng(
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {

    public GeoPoint toGeoPoint() {
        return new GeoPoint(lat, lng);
    }
}
