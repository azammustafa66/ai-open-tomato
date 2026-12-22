package com.tomato.live.order.service;

import com.tomato.live.order.model.MarkPaidResult;
import com.tomato.live.order.model.OrderRecord;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.order.repository.OrderRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order module's API for payments: the only way another module changes an order's payment status.
 * Joins the caller's transaction, so the payment event row and the order change commit together.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class OrderPayments {

    public static final String PAYMENT_EVENT = "PAYMENT";

    private final OrderRepository orders;

    /**
     * Compare-and-set PENDING to PAID, only while the order is not cancelled and its total equals
     * {@code amountCents}. On success a PAYMENT order event is recorded. When nothing matched, the order is
     * re-read to say why; it is not changed.
     */
    @Transactional
    public MarkPaidResult markPaid(UUID orderId, long amountCents, String paymentEventId) {
        if (orders.markPaid(orderId, amountCents) == 1) {
            orders.insertPaymentEvent(orderId, paymentEventId, amountCents);
            return MarkPaidResult.PAID;
        }
        return whyNotPaid(orders.find(orderId));
    }

    private static MarkPaidResult whyNotPaid(Optional<OrderRecord> order) {
        if (order.isEmpty()) {
            return MarkPaidResult.UNKNOWN_ORDER;
        }
        if (order.get().paymentStatus() == PaymentStatus.PAID) {
            return MarkPaidResult.ALREADY_PAID;
        }
        if (order.get().status() == OrderStatus.CANCELLED) {
            return MarkPaidResult.ORDER_CANCELLED;
        }
        return MarkPaidResult.AMOUNT_MISMATCH;
    }
}
