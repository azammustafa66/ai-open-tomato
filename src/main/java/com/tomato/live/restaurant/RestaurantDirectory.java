package com.tomato.live.restaurant;

import com.tomato.live.common.GeoPoint;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Creates restaurants. Lookups (pickup location for dispatch and ETA) come in later phases. */
@Service
public class RestaurantDirectory {

    private final JdbcClient jdbc;

    RestaurantDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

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
}
