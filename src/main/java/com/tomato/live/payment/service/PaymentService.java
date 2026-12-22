package com.tomato.live.payment.service;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.order.service.OrderPayments;
import com.tomato.live.payment.model.PaymentEvent;
import com.tomato.live.payment.model.PaymentOutcome;
import com.tomato.live.payment.repository.PaymentEventRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies one verified webhook event in one transaction: claim the event id (a replay is 409
 * DUPLICATE_EVENT and changes nothing), decide the outcome (marking the order paid through the order
 * module's {@link OrderPayments} API for payment.succeeded), and store the outcome.
 */
@Service
@RequiredArgsConstructor
public class PaymentService {

    static final String DUPLICATE_EVENT = "DUPLICATE_EVENT";

    /** Strict canonical form: {@link UUID#fromString} alone also accepts short forms such as "1-1-1-1-1". */
    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final PaymentEventRepository events;
    private final OrderPayments orders;

    @Transactional
    public PaymentOutcome process(PaymentEvent event) {
        if (!events.claim(event)) {
            throw new ApiException(HttpStatus.CONFLICT, DUPLICATE_EVENT, "This event id was already received");
        }
        PaymentOutcome outcome = decide(event);
        events.recordOutcome(event.eventId(), outcome);
        return outcome;
    }

    private PaymentOutcome decide(PaymentEvent event) {
        if (!event.isPaymentSucceeded()) {
            return PaymentOutcome.IGNORED_TYPE;
        }
        return orderId(event.orderId())
                .map(id -> PaymentOutcome.of(orders.markPaid(id, event.amountCents(), event.eventId())))
                .orElse(PaymentOutcome.UNKNOWN_ORDER);
    }

    private static Optional<UUID> orderId(String raw) {
        if (raw == null || !CANONICAL_UUID.matcher(raw).matches()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(raw));
    }
}
