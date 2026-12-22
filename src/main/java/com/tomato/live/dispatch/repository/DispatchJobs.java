package com.tomato.live.dispatch.repository;

import com.tomato.live.dispatch.model.DispatchJob;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The Postgres job queue. Due rows are claimed with FOR UPDATE SKIP LOCKED and leased by setting
 * {@code locked_until}; a worker that dies leaves the row to be claimed again when the lease runs out. Every
 * time is the database's {@code now()}.
 */
@Repository
@RequiredArgsConstructor
public class DispatchJobs {

    private final JdbcClient jdbc;

    /** Idempotent: an order has at most one DISPATCH job. */
    public void enqueueDispatch(UUID orderId) {
        jdbc.sql("""
                INSERT INTO dispatch_jobs (kind, order_id) VALUES ('DISPATCH', :orderId)
                ON CONFLICT DO NOTHING""")
                .param("orderId", orderId)
                .update();
    }

    /** The timeout job runs when the offer expires. True when it was inserted. */
    public boolean enqueueTimeout(UUID orderId, UUID offerId) {
        return jdbc.sql("""
                INSERT INTO dispatch_jobs (kind, order_id, offer_id, run_at)
                SELECT 'OFFER_TIMEOUT', order_id, id, expires_at FROM offers WHERE id = :offerId AND order_id = :orderId
                ON CONFLICT DO NOTHING""")
                .param("orderId", orderId)
                .param("offerId", offerId)
                .update() == 1;
    }

    /** Claims up to {@code limit} due, unleased jobs, oldest first; commits with the caller's transaction. */
    public List<DispatchJob> claim(int limit, Duration lease) {
        return jdbc.sql("""
                UPDATE dispatch_jobs SET locked_until = now() + make_interval(secs => CAST(:lease AS double precision)),
                                         attempts = attempts + 1
                WHERE id IN (SELECT id FROM dispatch_jobs
                             WHERE run_at <= now() AND (locked_until IS NULL OR locked_until <= now())
                             ORDER BY run_at
                             LIMIT :limit
                             FOR UPDATE SKIP LOCKED)
                RETURNING id, kind, order_id, offer_id""")
                .param("lease", lease.toSeconds())
                .param("limit", limit)
                .query((rs, n) -> new DispatchJob(rs.getLong("id"), DispatchJob.Kind.valueOf(rs.getString("kind")),
                        rs.getObject("order_id", UUID.class), rs.getObject("offer_id", UUID.class)))
                .list();
    }

    public void delete(long jobId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE id = :id").param("id", jobId).update();
    }

    void deleteDispatch(UUID orderId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE order_id = :orderId AND kind = 'DISPATCH'")
                .param("orderId", orderId)
                .update();
    }

    public void deleteTimeout(UUID offerId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE offer_id = :offerId AND kind = 'OFFER_TIMEOUT'")
                .param("offerId", offerId)
                .update();
    }

    public void deleteAllFor(UUID orderId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE order_id = :orderId").param("orderId", orderId).update();
    }

    /** Releases the lease and runs the job again after {@code delay}. */
    public void retryIn(long jobId, Duration delay) {
        jdbc.sql("""
                UPDATE dispatch_jobs SET run_at = now() + make_interval(secs => CAST(:delay AS double precision)),
                                         locked_until = NULL
                WHERE id = :id""")
                .param("id", jobId)
                .param("delay", delay.toMillis() / 1_000.0)
                .update();
    }

    /** Releases the lease and runs the timeout job again when its offer expires. */
    public void retryAtExpiry(long jobId, UUID offerId) {
        jdbc.sql("""
                UPDATE dispatch_jobs SET run_at = (SELECT expires_at FROM offers WHERE id = :offerId), locked_until = NULL
                WHERE id = :id""")
                .param("id", jobId)
                .param("offerId", offerId)
                .update();
    }
}
