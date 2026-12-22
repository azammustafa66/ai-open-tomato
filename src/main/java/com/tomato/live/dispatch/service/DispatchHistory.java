package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.dto.DispatchStats;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The dispatch module's read API for support: what dispatch has been through for one order. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class DispatchHistory {

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public DispatchStats stats(UUID orderId) {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM offers WHERE order_id = :id AND state = 'EXPIRED') AS expired,
                       (SELECT coalesce(max(greatest(attempts - 1, 0)), 0) FROM dispatch_jobs
                        WHERE order_id = :id AND kind = 'DISPATCH') AS retries""")
                .param("id", orderId)
                .query((rs, n) -> new DispatchStats(rs.getInt("expired"), rs.getInt("retries")))
                .single();
    }
}
