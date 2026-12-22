package com.tomato.live.payment;

import com.tomato.live.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "Signed payment provider webhook")
class PaymentWebhookController {

    static final String SIGNATURE_HEADER = "X-Signature";

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookController.class);

    private final WebhookSignatureVerifier verifier;
    private final WebhookEventReader reader;
    private final PaymentService service;

    PaymentWebhookController(WebhookSignatureVerifier verifier, WebhookEventReader reader, PaymentService service) {
        this.verifier = verifier;
        this.reader = reader;
        this.service = service;
    }

    /** Wire format of the success response. */
    record WebhookResponse(String eventId, PaymentOutcome outcome) {
    }

    /**
     * The body is taken as raw bytes so the signature is checked over exactly what was sent, before any JSON
     * parsing. Errors come in this order: 401 signature, 400 malformed or invalid body, 409 replay.
     */
    @PostMapping(value = "/webhook", consumes = MediaType.ALL_VALUE)
    @SecurityRequirements
    @Operation(summary = "Receive a payment provider event (no token; HMAC-signed)",
            description = "Header `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, \"<t>.<raw body>\")>`, "
                    + "timestamp within 300 s; any failure is 401 INVALID_SIGNATURE. Each event `id` is processed "
                    + "once; a replay is 409 DUPLICATE_EVENT. `payment.succeeded` marks the order PAID when "
                    + "`data.amount` (currency units) equals its total. Otherwise the event is stored and 200 "
                    + "returns its `outcome`: AMOUNT_MISMATCH, UNKNOWN_ORDER, ALREADY_PAID, ORDER_CANCELLED, or "
                    + "IGNORED_TYPE for other event types.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = WebhookRequest.class))))
    WebhookResponse receive(
            @Parameter(description = "t=<unix seconds>,v1=<hex HMAC-SHA256>", required = true)
            @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
            @RequestBody(required = false) byte[] body) {
        verified(signature, body);
        PaymentEvent event = reader.read(body);
        PaymentOutcome outcome = service.process(event);
        if (outcome != PaymentOutcome.APPLIED) {
            log.warn("Payment event {} (type {}) for order {} stored as {}",
                    event.eventId(), event.type(), event.orderId(), outcome);
        }
        return new WebhookResponse(event.eventId(), outcome);
    }

    private void verified(String signature, byte[] body) {
        try {
            verifier.verify(signature, body);
        } catch (ApiException e) {
            log.warn("Rejected payment webhook: {}", e.getMessage());
            throw e;
        }
    }
}
