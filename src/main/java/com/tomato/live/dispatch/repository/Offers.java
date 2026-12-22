package com.tomato.live.dispatch.repository;

import com.tomato.live.dispatch.dto.OfferSummary;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Hand-written SQL for offers. Every state change is a compare-and-set on {@code state} (and, where it matters,
 * {@code expires_at} against the database clock); callers check the affected rows.
 */
@Repository
@RequiredArgsConstructor
public class Offers {

    private final JdbcClient jdbc;

    /**
     * Inserts a PENDING offer only while the order is READY with no rider, holding a share lock on the order
     * row until commit. False when the order no longer wants a rider or already has a pending offer.
     */
    public boolean insertPending(UUID offerId, UUID orderId, UUID riderId, int ttlSeconds) {
        return jdbc.sql("""
                INSERT INTO offers (id, order_id, rider_id, state, expires_at)
                SELECT :offerId, o.id, :riderId, 'PENDING', now() + make_interval(secs => CAST(:ttl AS double precision))
                FROM orders o
                WHERE o.id = :orderId AND o.status = 'READY' AND o.rider_id IS NULL
                FOR SHARE OF o
                ON CONFLICT DO NOTHING""")
                .param("offerId", offerId)
                .param("orderId", orderId)
                .param("riderId", riderId)
                .param("ttl", ttlSeconds)
                .update() == 1;
    }

    /** Riders this order was already offered to, in any state. */
    public Set<UUID> ridersAlreadyOffered(UUID orderId, Collection<UUID> riderIds) {
        if (riderIds.isEmpty()) {
            return Set.of();
        }
        return jdbc.sql("SELECT DISTINCT rider_id FROM offers WHERE order_id = :orderId AND rider_id IN (:riders)")
                .param("orderId", orderId)
                .param("riders", riderIds)
                .query(UUID.class)
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Locks the order of this rider's offer (FOR UPDATE), the first lock every offer decision takes. Empty when
     * the offer does not exist or is not this rider's.
     */
    public Optional<UUID> lockOrderOf(UUID offerId, UUID riderId) {
        return jdbc.sql("""
                SELECT o.id FROM orders o JOIN offers f ON f.order_id = o.id
                WHERE f.id = :offerId AND f.rider_id = :riderId
                FOR UPDATE OF o""")
                .param("offerId", offerId)
                .param("riderId", riderId)
                .query(UUID.class)
                .optional();
    }

    public void lockOrder(UUID orderId) {
        jdbc.sql("SELECT id FROM orders WHERE id = :id FOR UPDATE").param("id", orderId).query(UUID.class).optional();
    }

    /** PENDING to ACCEPTED, only before expiry by the database clock. */
    public boolean accept(UUID offerId, UUID riderId) {
        return jdbc.sql("""
                UPDATE offers SET state = 'ACCEPTED', decided_at = now()
                WHERE id = :offerId AND rider_id = :riderId AND state = 'PENDING' AND expires_at > now()""")
                .param("offerId", offerId)
                .param("riderId", riderId)
                .update() == 1;
    }

    /** PENDING to EXPIRED, only once expired by the database clock. Returns the rider whose slot to release. */
    public Optional<UUID> expire(UUID offerId) {
        return jdbc.sql("""
                UPDATE offers SET state = 'EXPIRED', decided_at = now()
                WHERE id = :offerId AND state = 'PENDING' AND expires_at <= now()
                RETURNING rider_id""")
                .param("offerId", offerId)
                .query(UUID.class)
                .optional();
    }

    /** Still PENDING and not yet due: a timeout job that ran early. */
    public boolean isPendingAndUnexpired(UUID offerId) {
        return jdbc.sql("SELECT count(*) FROM offers WHERE id = :offerId AND state = 'PENDING' AND expires_at > now()")
                .param("offerId", offerId)
                .query(Integer.class)
                .single() > 0;
    }

    /** One offer, from {@code from} to CANCELLED. */
    public boolean cancel(UUID offerId, String from) {
        return jdbc.sql("""
                UPDATE offers SET state = 'CANCELLED', decided_at = COALESCE(decided_at, now())
                WHERE id = :offerId AND state = :from""")
                .param("offerId", offerId)
                .param("from", from)
                .update() == 1;
    }

    /** Every open (PENDING or ACCEPTED) offer of the order to CANCELLED. Returns the riders to release. */
    public List<UUID> cancelOpen(UUID orderId) {
        return jdbc.sql("""
                UPDATE offers SET state = 'CANCELLED', decided_at = COALESCE(decided_at, now())
                WHERE order_id = :orderId AND state IN ('PENDING', 'ACCEPTED')
                RETURNING rider_id""")
                .param("orderId", orderId)
                .query(UUID.class)
                .list();
    }

    public Optional<UUID> acceptedRider(UUID orderId) {
        return jdbc.sql("SELECT rider_id FROM offers WHERE order_id = :orderId AND state = 'ACCEPTED'")
                .param("orderId", orderId)
                .query(UUID.class)
                .optional();
    }

    /** The rider's offers that can still be accepted, oldest first. */
    public List<OfferSummary> pendingFor(UUID riderId) {
        return jdbc.sql("""
                SELECT id, order_id FROM offers
                WHERE rider_id = :riderId AND state = 'PENDING' AND expires_at > now()
                ORDER BY created_at, id""")
                .param("riderId", riderId)
                .query((rs, n) -> new OfferSummary(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class)))
                .list();
    }
}
