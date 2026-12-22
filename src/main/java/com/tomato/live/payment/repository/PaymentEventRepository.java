package com.tomato.live.payment.repository;

import com.tomato.live.payment.model.PaymentEvent;
import com.tomato.live.payment.model.PaymentOutcome;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payment_events. */
@Repository
@RequiredArgsConstructor
public class PaymentEventRepository {

    private final JdbcClient jdbc;

    /**
     * The replay guard. Concurrent claims of one event id serialize on the primary key: the losers wait for
     * the winner's transaction and then insert nothing. True when this call won the id.
     */
    public boolean claim(PaymentEvent event) {
        return jdbc.sql("""
                INSERT INTO payment_events (event_id, type, order_id, amount_cents)
                VALUES (:eventId, :type, :orderId, :amount)
                ON CONFLICT (event_id) DO NOTHING""")
                .param("eventId", event.eventId())
                .param("type", event.type())
                .param("orderId", event.orderId())
                .param("amount", event.amountCents())
                .update() == 1;
    }

    /** Sets the outcome of a row this transaction claimed. */
    public void recordOutcome(String eventId, PaymentOutcome outcome) {
        int updated = jdbc.sql("UPDATE payment_events SET outcome = :outcome WHERE event_id = :eventId")
                .param("outcome", outcome.name())
                .param("eventId", eventId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("payment event row vanished before its outcome was recorded");
        }
    }
}
