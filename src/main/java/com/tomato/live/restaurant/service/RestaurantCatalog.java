package com.tomato.live.restaurant.service;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.restaurant.dto.RestaurantPage;
import com.tomato.live.restaurant.dto.RestaurantSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Read side of the restaurant list. Distance is great-circle (haversine) and computed in SQL, so the database
 * filters by radius, sorts nearest first and pages before any row reaches the app.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RestaurantCatalog {

    private static final double METERS_PER_KM = 1_000.0;

    /** Haversine distance in metres from (:lat, :lng); least() keeps rounding from pushing asin past 1. */
    private static final String DISTANCE_M = """
            2 * :earthRadius * asin(least(1, sqrt(
                power(sin(radians(lat - :lat) / 2), 2)
                + cos(radians(:lat)) * cos(radians(lat)) * power(sin(radians(lng - :lng) / 2), 2))))""";

    private static final String NEARBY = "SELECT id, name, lat, lng, " + DISTANCE_M + " AS distance_m FROM restaurants";

    private final JdbcClient jdbc;

    /** Every restaurant, by name, with no distance. */
    public RestaurantPage all(int page, int size) {
        List<RestaurantSummary> rows = jdbc.sql("""
                        SELECT id, name, lat, lng FROM restaurants
                        ORDER BY name, id
                        LIMIT :size OFFSET :offset""")
                .param("size", size)
                .param("offset", (long) page * size)
                .query((rs, n) -> summary(rs, null))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM restaurants").query(Long.class).single();
        return new RestaurantPage(rows, page, size, total);
    }

    /** Restaurants within {@code radiusKm} of {@code point}, nearest first (ties by id). */
    public RestaurantPage near(GeoPoint point, double radiusKm, int page, int size) {
        double radiusM = radiusKm * METERS_PER_KM;
        List<RestaurantSummary> rows = jdbc.sql("WITH d AS (" + NEARBY + ") "
                        + "SELECT * FROM d WHERE distance_m <= :radius ORDER BY distance_m, id "
                        + "LIMIT :size OFFSET :offset")
                .param("earthRadius", GeoPoint.EARTH_RADIUS_METERS)
                .param("lat", point.lat())
                .param("lng", point.lng())
                .param("radius", radiusM)
                .param("size", size)
                .param("offset", (long) page * size)
                .query((rs, n) -> summary(rs, Math.round(rs.getDouble("distance_m")) / METERS_PER_KM))
                .list();
        long total = jdbc.sql("WITH d AS (" + NEARBY + ") SELECT count(*) FROM d WHERE distance_m <= :radius")
                .param("earthRadius", GeoPoint.EARTH_RADIUS_METERS)
                .param("lat", point.lat())
                .param("lng", point.lng())
                .param("radius", radiusM)
                .query(Long.class)
                .single();
        return new RestaurantPage(rows, page, size, total);
    }

    private static RestaurantSummary summary(ResultSet rs, Double distanceKm) throws SQLException {
        return new RestaurantSummary(rs.getObject("id", UUID.class), rs.getString("name"),
                new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")), distanceKm);
    }
}
