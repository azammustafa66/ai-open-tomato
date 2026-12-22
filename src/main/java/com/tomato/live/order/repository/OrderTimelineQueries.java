package com.tomato.live.order.repository;

import com.tomato.live.order.dto.LateOrder;
import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.dto.TimelineEvent;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.order.service.OrderTimeline;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The SQL behind {@link OrderTimeline}. */
@Repository
@RequiredArgsConstructor
public class OrderTimelineQueries {

    private static final String ACTIVE = "status NOT IN ('DELIVERED', 'CANCELLED')";

    private final JdbcClient jdbc;

    public Optional<OrderFacts> order(UUID orderId) {
        return jdbc.sql("""
                SELECT id, customer_id, restaurant_id, rider_id, status, payment_status, created_at, ready_at,
                       assigned_at, delay_reason
                FROM orders WHERE id = :id""")
                .param("id", orderId)
                .query((rs, n) -> toFacts(rs, List.of()))
                .optional();
    }

    public List<TimelineEvent> events(UUID orderId) {
        return jdbc.sql("""
                SELECT type, from_status, to_status, actor_role, at
                FROM order_events WHERE order_id = :id ORDER BY id""")
                .param("id", orderId)
                .query((rs, n) -> new TimelineEvent(rs.getString("type"), status(rs, "from_status"),
                        status(rs, "to_status"), rs.getString("actor_role"), instant(rs, "at")))
                .list();
    }

    public List<UUID> activeOrderIds(int limit) {
        return jdbc.sql("SELECT id FROM orders WHERE " + ACTIVE + " ORDER BY created_at LIMIT :limit")
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    /** Compare-and-set: only an active order, and only when the reason actually changes. */
    public int recordDelayReason(UUID orderId, String reason, Instant at) {
        return jdbc.sql("UPDATE orders SET delay_reason = :reason, delay_classified_at = :at WHERE id = :id AND "
                        + ACTIVE + " AND delay_reason IS DISTINCT FROM :reason")
                .param("reason", reason)
                .param("at", Timestamp.from(at))
                .param("id", orderId)
                .update();
    }

    public List<LateOrder> lateOrders(int limit) {
        return jdbc.sql("""
                SELECT id, status, delay_reason, delay_classified_at FROM orders
                WHERE delay_reason <> 'ON_TIME' AND %s
                ORDER BY delay_classified_at, id LIMIT :limit""".formatted(ACTIVE))
                .param("limit", limit)
                .query((rs, n) -> new LateOrder(rs.getObject("id", UUID.class), status(rs, "status"),
                        rs.getString("delay_reason"), instant(rs, "delay_classified_at")))
                .list();
    }

    private static OrderFacts toFacts(ResultSet rs, List<TimelineEvent> timeline) throws SQLException {
        return new OrderFacts(
                rs.getObject("id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class),
                rs.getObject("rider_id", UUID.class),
                status(rs, "status"),
                PaymentStatus.valueOf(rs.getString("payment_status")),
                instant(rs, "created_at"),
                instant(rs, "ready_at"),
                instant(rs, "assigned_at"),
                rs.getString("delay_reason"),
                timeline);
    }

    private static OrderStatus status(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : OrderStatus.valueOf(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
