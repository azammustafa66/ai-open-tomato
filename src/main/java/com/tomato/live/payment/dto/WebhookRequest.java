package com.tomato.live.payment.dto;

import com.tomato.live.payment.service.WebhookEventReader;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * SPEC.md's webhook body: {@code {"id", "type": "payment.succeeded", "data": {"order_id", "amount"}}}.
 * {@code data} is checked only for {@code payment.succeeded}; see {@link WebhookEventReader}.
 */
@Schema(description = "A payment provider event")
public record WebhookRequest(
        @Schema(description = "Provider event id; each id is processed once", example = "evt_123")
        @NotBlank @Size(max = WebhookRequest.MAX_TEXT) String id,
        @Schema(description = "Event type; only payment.succeeded changes an order", example = "payment.succeeded")
        @NotBlank @Size(max = WebhookRequest.MAX_TEXT) String type,
        Data data) {

    static final int MAX_TEXT = 255;
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded";

    @Schema(description = "The paid order and amount")
    public record Data(
            @Schema(description = "The order id", example = "3f2a6c1e-8a3b-4b8e-9a51-2a6c1e8a3b4b")
            @NotBlank @Size(max = MAX_TEXT) String orderId,
            @Schema(description = "Amount paid in currency units (up to 2 decimals); must equal the order total",
                    example = "12.50")
            @NotNull @Positive @Digits(integer = 15, fraction = 2) BigDecimal amount) {

        /** Trailing zeros are not precision: "10.000" is the same amount as "10.00". */
        public Data {
            amount = amount == null ? null : amount.stripTrailingZeros();
        }
    }
}
