package com.tomato.live.eval;

import com.tomato.live.common.GeoPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** SPEC.md hook body. Missing counts mean 0; a missing {@code rider_capacity} means 2. */
record EvalActorsRequest(
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer riders,
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer restaurants,
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer customers,
        @NotNull @Valid Near near,
        @Min(1) @Max(EvalActorsRequest.MAX_CAPACITY) Integer riderCapacity) {

    static final int MAX_PER_KIND = 1000;
    static final int MAX_CAPACITY = 10;
    static final int DEFAULT_CAPACITY = 2;

    record Near(
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {

        GeoPoint toGeoPoint() {
            return new GeoPoint(lat, lng);
        }
    }

    int riderCount() {
        return riders == null ? 0 : riders;
    }

    int restaurantCount() {
        return restaurants == null ? 0 : restaurants;
    }

    int customerCount() {
        return customers == null ? 0 : customers;
    }

    int capacity() {
        return riderCapacity == null ? DEFAULT_CAPACITY : riderCapacity;
    }
}
