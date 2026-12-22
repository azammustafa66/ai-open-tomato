package com.tomato.live.eval.dto;

import com.tomato.live.common.model.LatLng;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** SPEC.md hook body. Missing counts mean 0; a missing {@code rider_capacity} means 2. */
public record EvalActorsRequest(
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer riders,
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer restaurants,
        @Min(0) @Max(EvalActorsRequest.MAX_PER_KIND) Integer customers,
        @NotNull @Valid LatLng near,
        @Min(1) @Max(EvalActorsRequest.MAX_CAPACITY) Integer riderCapacity) {

    static final int MAX_PER_KIND = 1000;
    static final int MAX_CAPACITY = 10;
    static final int DEFAULT_CAPACITY = 2;

    public int riderCount() {
        return riders == null ? 0 : riders;
    }

    public int restaurantCount() {
        return restaurants == null ? 0 : restaurants;
    }

    public int customerCount() {
        return customers == null ? 0 : customers;
    }

    public int capacity() {
        return riderCapacity == null ? DEFAULT_CAPACITY : riderCapacity;
    }
}
