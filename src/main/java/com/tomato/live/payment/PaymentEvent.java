package com.tomato.live.payment;

/**
 * A verified, validated webhook event as stored. {@code orderId} is the raw payload value; for event types
 * other than payment.succeeded, {@code orderId} and {@code amountCents} are null when absent or invalid.
 */
record PaymentEvent(String eventId, String type, String orderId, Long amountCents) {

    boolean isPaymentSucceeded() {
        return WebhookRequest.PAYMENT_SUCCEEDED.equals(type);
    }
}
