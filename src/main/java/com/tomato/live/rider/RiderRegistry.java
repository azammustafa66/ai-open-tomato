package com.tomato.live.rider;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Creates riders. Capacity reserve/release (the load compare-and-set) arrives with dispatch in Phase 6. */
@Service
public class RiderRegistry {

    private final JdbcClient jdbc;

    RiderRegistry(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A rider for an existing RIDER user, starting with no load. */
    public UUID register(UUID userId, int capacity) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO riders (id, user_id, capacity) VALUES (:id, :userId, :capacity)")
                .param("id", id)
                .param("userId", userId)
                .param("capacity", capacity)
                .update();
        return id;
    }
}
