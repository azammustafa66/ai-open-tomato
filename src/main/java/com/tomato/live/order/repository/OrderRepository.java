package com.tomato.live.order.repository;

import com.tomato.live.auth.model.Role;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.model.IdempotencyKey;
import com.tomato.live.order.model.NewOrder;
import com.tomato.live.order.model.OrderRecord;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.order.model.Transition;
import com.tomato.live.order.service.OrderAssignment;
import com.tomato.live.order.service.OrderPayments;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for orders, their items, events and idempotency keys. */
@Repository
@RequiredArgsConstructor
public class OrderRepository {

    /** A stored Idempotency-Key: what was sent with it and which order it created. */
    public record StoredKey(String requestHash, UUID orderId) {
    }

    private static final Map<Transition.Party, String> PARTY_COLUMN = Map.of(
            Transition.Party.CUSTOMER, "customer_id",
            Transition.Party.RESTAURANT, "restaurant_id",
            Transition.Party.RIDER, "rider_id");

    private final JdbcClient jdbc;

    /**
     * Claims the key for a new order. Concurrent claims of one key serialize on the primary key: the loser
     * waits for the winner's transaction and then inserts nothing. True when this call won the key.
     */
    public boolean claimKey(UUID customerId, IdempotencyKey key, String requestHash, UUID orderId) {
        return jdbc.sql("""
                INSERT INTO idempotency_keys (customer_id, key, request_hash, order_id)
                VALUES (:customerId, :key, :hash, :orderId)
                ON CONFLICT (customer_id, key) DO NOTHING""")
                .param("customerId", customerId)
                .param("key", key.value())
                .param("hash", requestHash)
                .param("orderId", orderId)
                .update() == 1;
    }

    public Optional<StoredKey> findKey(UUID customerId, IdempotencyKey key) {
        return jdbc.sql("SELECT request_hash, order_id FROM idempotency_keys WHERE customer_id = :customerId AND key = :key")
                .param("customerId", customerId)
                .param("key", key.value())
                .query((rs, n) -> new StoredKey(rs.getString("request_hash"), rs.getObject("order_id", UUID.class)))
                .optional();
    }

    public void insert(UUID id, UUID customerId, NewOrder order) {
        GeoPoint delivery = order.delivery();
        jdbc.sql("""
                INSERT INTO orders (id, customer_id, restaurant_id, status, payment_status, total_cents,
                                    delivery_lat, delivery_lng)
                VALUES (:id, :customerId, :restaurantId, 'PLACED', 'PENDING', :total, :lat, :lng)""")
                .param("id", id)
                .param("customerId", customerId)
                .param("restaurantId", order.restaurantId())
                .param("total", order.totalCents())
                .param("lat", delivery == null ? null : delivery.lat())
                .param("lng", delivery == null ? null : delivery.lng())
                .update();
        List<NewOrder.Item> items = order.items();
        for (int position = 0; position < items.size(); position++) {
            NewOrder.Item item = items.get(position);
            jdbc.sql("""
                    INSERT INTO order_items (order_id, position, name, quantity, price_cents)
                    VALUES (:orderId, :position, :name, :quantity, :price)""")
                    .param("orderId", id)
                    .param("position", position)
                    .param("name", item.name())
                    .param("quantity", item.quantity())
                    .param("price", item.priceCents())
                    .update();
        }
    }

    /**
     * The compare-and-set behind every status change: matches only while the order is still in
     * {@code from} and every guard of the transition holds. Returns the affected row count (0 or 1).
     */
    public int compareAndSet(UUID id, Transition transition, UUID actorId) {
        StringBuilder sql = new StringBuilder("UPDATE orders SET status = :to, updated_at = now(), version = version + 1");
        if (transition.to() == OrderStatus.READY) {
            sql.append(", ready_at = now()");
        }
        sql.append(" WHERE id = :id AND status = :from");
        if (transition.requiresPayment()) {
            sql.append(" AND payment_status = 'PAID'");
        }
        String partyColumn = PARTY_COLUMN.get(transition.party());
        if (partyColumn != null) {
            sql.append(" AND ").append(partyColumn).append(" = :actorId");
        }
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("to", transition.to().name())
                .param("id", id)
                .param("from", transition.from().name());
        if (partyColumn != null) {
            statement = statement.param("actorId", actorId);
        }
        return statement.update();
    }

    /**
     * The mark-paid compare-and-set: matches only an unpaid, uncancelled order whose total equals the amount.
     * Returns the affected row count (0 or 1); concurrent payments for one order serialize on the row.
     */
    public int markPaid(UUID id, long amountCents) {
        return jdbc.sql("""
                UPDATE orders SET payment_status = 'PAID', updated_at = now(), version = version + 1
                WHERE id = :id AND payment_status = 'PENDING' AND status <> 'CANCELLED' AND total_cents = :amount""")
                .param("id", id)
                .param("amount", amountCents)
                .update();
    }

    /** A PAYMENT audit row: written by the system, so actor_role SYSTEM and no actor id. */
    public void insertPaymentEvent(UUID orderId, String paymentEventId, long amountCents) {
        jdbc.sql("""
                INSERT INTO order_events (order_id, type, actor_role, actor_id, data)
                VALUES (:orderId, :type, 'SYSTEM', NULL,
                        jsonb_build_object('event_id', CAST(:eventId AS text), 'amount_cents', CAST(:amount AS bigint)))""")
                .param("orderId", orderId)
                .param("type", OrderPayments.PAYMENT_EVENT)
                .param("eventId", paymentEventId)
                .param("amount", amountCents)
                .update();
    }

    /** The assignment compare-and-set: READY with no rider yet. Returns the affected row count (0 or 1). */
    public int assignRider(UUID id, UUID riderId) {
        return jdbc.sql("""
                UPDATE orders SET rider_id = :riderId, assigned_at = now(), updated_at = now(), version = version + 1
                WHERE id = :id AND status = 'READY' AND rider_id IS NULL""")
                .param("id", id)
                .param("riderId", riderId)
                .update();
    }

    /** A RIDER_ASSIGNED audit row: the rider is the actor; the status does not change. */
    public void insertRiderAssignedEvent(UUID orderId, UUID riderId) {
        jdbc.sql("""
                INSERT INTO order_events (order_id, type, actor_role, actor_id, data)
                VALUES (:orderId, :type, 'RIDER', :riderId, jsonb_build_object('rider_id', CAST(:riderId AS text)))""")
                .param("orderId", orderId)
                .param("type", OrderAssignment.RIDER_ASSIGNED_EVENT)
                .param("riderId", riderId)
                .update();
    }

    public void insertEvent(UUID orderId, String type, OrderStatus from, OrderStatus to, Role actorRole, UUID actorId) {
        jdbc.sql("""
                INSERT INTO order_events (order_id, type, from_status, to_status, actor_role, actor_id)
                VALUES (:orderId, :type, :from, :to, :role, :actorId)""")
                .param("orderId", orderId)
                .param("type", type)
                .param("from", from == null ? null : from.name())
                .param("to", to.name())
                .param("role", actorRole.name())
                .param("actorId", actorId)
                .update();
    }

    public Optional<OrderRecord> find(UUID id) {
        return jdbc.sql("""
                SELECT id, customer_id, restaurant_id, rider_id, status, payment_status, total_cents,
                       delivery_lat, delivery_lng, ready_at, created_at, updated_at
                FROM orders WHERE id = :id""")
                .param("id", id)
                .query((rs, n) -> toRecord(rs, List.of()))
                .optional()
                .map(order -> order.withItems(itemsOf(id)));
    }

    private List<NewOrder.Item> itemsOf(UUID orderId) {
        return jdbc.sql("SELECT name, quantity, price_cents FROM order_items WHERE order_id = :id ORDER BY position")
                .param("id", orderId)
                .query((rs, n) -> new NewOrder.Item(rs.getString("name"), rs.getInt("quantity"), rs.getLong("price_cents")))
                .list();
    }

    private static OrderRecord toRecord(ResultSet rs, List<NewOrder.Item> items) throws SQLException {
        Double lat = rs.getObject("delivery_lat", Double.class);
        Double lng = rs.getObject("delivery_lng", Double.class);
        return new OrderRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class),
                rs.getObject("rider_id", UUID.class),
                OrderStatus.valueOf(rs.getString("status")),
                PaymentStatus.valueOf(rs.getString("payment_status")),
                rs.getLong("total_cents"),
                lat == null || lng == null ? null : new GeoPoint(lat, lng),
                instant(rs, "ready_at"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                items);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
