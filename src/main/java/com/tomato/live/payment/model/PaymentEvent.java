package com.tomato.live.payment.model;

import com.tomato.live.payment.dto.WebhookRequest;

/**
 * A verified, validated webhook event as stored. {@code orderId} is the raw payload value; for event types
 * other than payment.succeeded, {@code orderId} and {@code amountCents} are null when absent or invalid.
 */
public record PaymentEvent(String eventId, String type, String orderId, Long amountCents) {

    public boolean isPaymentSucceeded() {
        return WebhookRequest.PAYMENT_SUCCEEDED.equals(type);
    }
}
