package com.tomato.live.rider.service;

import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** Creates riders. Their load is changed only through {@link RiderCapacity}. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class RiderRegistry {

    private final JdbcClient jdbc;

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

    /** The rider id owned by a user, if that user has one. */
    public Optional<UUID> findIdByUserId(UUID userId) {
        return jdbc.sql("SELECT id FROM riders WHERE user_id = :userId")
                .param("userId", userId)
                .query(UUID.class)
                .optional();
    }
}
