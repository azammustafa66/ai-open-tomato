package com.tomato.live.restaurant.controller;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.restaurant.dto.RestaurantPage;
import com.tomato.live.restaurant.service.RestaurantCatalog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Restaurants", description = "Find a restaurant to order from")
@RequiredArgsConstructor
class RestaurantController {

    static final double DEFAULT_RADIUS_KM = 10;
    static final String DEFAULT_PAGE_SIZE = "20";
    static final String NEEDS_BOTH = "lat and lng must be given together";
    static final String NEEDS_POINT = "radius_km needs lat and lng";

    private final RestaurantCatalog catalog;

    @GetMapping("/api/restaurants")
    @Operation(summary = "List restaurants, nearest first (any signed-in role)",
            description = "With lat and lng: restaurants within radius_km (default 10, max 50), nearest first, "
                    + "each with distance_km. Without them: every restaurant by name, distance_km null. "
                    + "Paged with page (from 0) and size (default 20, max 100); total counts every match. "
                    + "Use a restaurant's id as restaurant_id in POST /api/orders.")
    RestaurantPage list(
            @RequestParam(required = false) @DecimalMin("-90") @DecimalMax("90") Double lat,
            @RequestParam(required = false) @DecimalMin("-180") @DecimalMax("180") Double lng,
            @RequestParam(name = "radius_km", required = false) @DecimalMin(value = "0", inclusive = false)
                    @DecimalMax("50") Double radiusKm,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(100) int size) {
        if (lat == null && lng == null) {
            if (radiusKm != null) {
                throw ApiException.validationFailed(List.of(new FieldViolation("lat", NEEDS_POINT)));
            }
            return catalog.all(page, size);
        }
        if (lat == null || lng == null) {
            String missing = lat == null ? "lat" : "lng";
            throw ApiException.validationFailed(List.of(new FieldViolation(missing, NEEDS_BOTH)));
        }
        double radius = radiusKm != null ? radiusKm : DEFAULT_RADIUS_KM;
        return catalog.near(new GeoPoint(lat, lng), radius, page, size);
    }
}
