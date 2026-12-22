package com.tomato.live.payment.service;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import com.tomato.live.common.model.Money;
import com.tomato.live.payment.dto.WebhookRequest;
import com.tomato.live.payment.model.PaymentEvent;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns the raw (already signature-checked) body into a {@link PaymentEvent}: 400 MALFORMED_REQUEST for a
 * missing or unreadable body, 400 VALIDATION_FAILED for bad fields. {@code data} and its fields are required
 * only for payment.succeeded; other types keep whatever valid data they carry and drop the rest.
 */
@Component
@RequiredArgsConstructor
public class WebhookEventReader {

    private static final String DATA = "data";
    private static final String ORDER_ID = "orderId";
    private static final String AMOUNT = "amount";

    private final ObjectMapper json;
    private final Validator validator;

    public PaymentEvent read(byte[] body) {
        WebhookRequest request = parse(body);
        List<FieldViolation> errors = new ArrayList<>(violations("", request));
        boolean succeeded = WebhookRequest.PAYMENT_SUCCEEDED.equals(request.type());
        WebhookRequest.Data data = request.data();
        if (succeeded && data == null) {
            errors.add(new FieldViolation(DATA, "must not be null"));
        } else if (succeeded) {
            errors.addAll(violations(DATA + ".", data));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validationFailed(sorted(errors));
        }
        return new PaymentEvent(request.id(), request.type(), validOrderId(data), validAmountCents(data));
    }

    private WebhookRequest parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw ApiException.malformedRequest();
        }
        try {
            WebhookRequest request = json.readValue(body, WebhookRequest.class);
            if (request == null) {
                throw ApiException.malformedRequest();
            }
            return request;
        } catch (JacksonException e) {
            throw ApiException.malformedRequest();
        }
    }

    private <T> List<FieldViolation> violations(String prefix, T target) {
        Set<ConstraintViolation<T>> found = validator.validate(target);
        return found.stream()
                .map(v -> FieldViolation.ofJavaPath(prefix + v.getPropertyPath(), v.getMessage()))
                .toList();
    }

    private String validOrderId(WebhookRequest.Data data) {
        return isValid(data, ORDER_ID) ? data.orderId() : null;
    }

    private Long validAmountCents(WebhookRequest.Data data) {
        return isValid(data, AMOUNT) ? Money.toCents(data.amount()) : null;
    }

    private boolean isValid(WebhookRequest.Data data, String property) {
        return data != null && validator.validateProperty(data, property).isEmpty();
    }

    private static List<FieldViolation> sorted(List<FieldViolation> errors) {
        return errors.stream()
                .sorted(Comparator.comparing(FieldViolation::field).thenComparing(FieldViolation::message))
                .toList();
    }
}
