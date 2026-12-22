package com.tomato.live.restaurant.service;

import com.tomato.live.common.model.GeoPoint;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** Creates restaurants and answers where they are (the pickup point dispatch searches around). */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class RestaurantDirectory {

    private final JdbcClient jdbc;

    /** A restaurant at a fixed location, owned by an existing RESTAURANT user. */
    public UUID register(UUID userId, String name, GeoPoint location) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO restaurants (id, user_id, name, lat, lng)
                VALUES (:id, :userId, :name, :lat, :lng)""")
                .param("id", id)
                .param("userId", userId)
                .param("name", name)
                .param("lat", location.lat())
                .param("lng", location.lng())
                .update();
        return id;
    }

    public boolean exists(UUID restaurantId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM restaurants WHERE id = :id)")
                .param("id", restaurantId)
                .query(Boolean.class)
                .single();
    }

    /** The restaurant id owned by a user, if that user has one. */
    public Optional<UUID> findIdByUserId(UUID userId) {
        return jdbc.sql("SELECT id FROM restaurants WHERE user_id = :userId")
                .param("userId", userId)
                .query(UUID.class)
                .optional();
    }

    /** Where the restaurant is, if it exists. */
    public Optional<GeoPoint> location(UUID restaurantId) {
        return jdbc.sql("SELECT lat, lng FROM restaurants WHERE id = :id")
                .param("id", restaurantId)
                .query((rs, n) -> new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")))
                .optional();
    }
}
