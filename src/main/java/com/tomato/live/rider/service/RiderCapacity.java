package com.tomato.live.rider.service;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * A rider's load against their capacity: the only way another module changes {@code riders.load}. Both changes
 * are compare-and-set UPDATEs that join the caller's transaction; the riders_load_within_capacity CHECK is the
 * backstop.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class RiderCapacity {

    private final JdbcClient jdbc;

    /** Takes one slot. False when the rider is already full (or unknown): nothing changed. */
    public boolean reserve(UUID riderId) {
        return jdbc.sql("UPDATE riders SET load = load + 1 WHERE id = :id AND load < capacity")
                .param("id", riderId)
                .update() == 1;
    }

    /** Gives one slot back. False when the rider had no load (or is unknown): nothing changed. */
    public boolean release(UUID riderId) {
        return jdbc.sql("UPDATE riders SET load = load - 1 WHERE id = :id AND load > 0")
                .param("id", riderId)
                .update() == 1;
    }

    /** Which of these riders have a free slot right now (a hint: {@link #reserve} decides). */
    public Set<UUID> withSpareCapacity(Collection<UUID> riderIds) {
        if (riderIds.isEmpty()) {
            return Set.of();
        }
        return jdbc.sql("SELECT id FROM riders WHERE id IN (:ids) AND load < capacity")
                .param("ids", riderIds)
                .query(UUID.class)
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableSet());
    }
}
