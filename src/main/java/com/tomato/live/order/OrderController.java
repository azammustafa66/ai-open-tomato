package com.tomato.live.order;

import com.tomato.live.auth.CurrentActor;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.FieldViolation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Idempotent order creation, the order lifecycle, and order lookup")
class OrderController {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final OrderService service;
    private final ObjectMapper json;
    private final SpringValidatorAdapter validator;

    OrderController(OrderService service, ObjectMapper json, Validator validator) {
        this.service = service;
        this.json = json;
        this.validator = new SpringValidatorAdapter(validator);
    }

    /**
     * The body is read as bytes and parsed here, after the role check and the Idempotency-Key check, so
     * errors come in this order: 401/403, missing or bad key, malformed or invalid body, key reuse, unknown
     * restaurant. An invalid request never touches the key table.
     */
    @PostMapping(consumes = MediaType.ALL_VALUE)
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Place an order (CUSTOMER)",
            description = "Requires an `Idempotency-Key` header (1-255 printable ASCII). Retrying with the same key "
                    + "and an equivalent body returns the original order (201, `Idempotent-Replayed: true`); the "
                    + "same key with a different body is 409 IDEMPOTENCY_KEY_REUSED. Send `items`, `total`, or "
                    + "both (then `total` must equal the items' sum). 404 RESTAURANT_NOT_FOUND for an unknown "
                    + "restaurant.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = CreateOrderRequest.class))))
    ResponseEntity<OrderView> create(
            @AuthenticationPrincipal CurrentActor actor,
            @Parameter(description = "Client-chosen key, unique per order attempt", required = true)
            @RequestHeader(value = IdempotencyKey.HEADER, required = false) String rawKey,
            @RequestBody(required = false) byte[] body) {
        IdempotencyKey key = IdempotencyKey.parse(rawKey);
        NewOrder order = validated(parse(body)).toNewOrder();
        OrderService.Created created = service.create(actor, key, order);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (created.replayed()) {
            response = response.header(REPLAYED_HEADER, "true");
        }
        return response.body(created.order());
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')")
    @Operation(summary = "Move an order to a new status, or cancel it",
            description = "RESTAURANT: PLACED->ACCEPTED (paid orders only, else 409 PAYMENT_PENDING), ACCEPTED->READY. "
                    + "RIDER (assigned): READY->PICKED_UP->DELIVERED. CANCELLED: customer from PLACED; restaurant "
                    + "from PLACED or ACCEPTED; admin from PLACED, ACCEPTED or READY. 409 ILLEGAL_TRANSITION for "
                    + "any other move or a lost race, 403 for a legal move by the wrong role, 404 ORDER_NOT_FOUND "
                    + "if you are not a party to the order.")
    OrderView changeStatus(
            @AuthenticationPrincipal CurrentActor actor,
            @PathVariable UUID id,
            @Valid @RequestBody StatusChangeRequest request) {
        return service.changeStatus(actor, id, request.status());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')")
    @Operation(summary = "Get an order",
            description = "Visible to its customer, its restaurant, its assigned rider and admins; "
                    + "404 ORDER_NOT_FOUND for anyone else.")
    OrderView get(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        return service.get(actor, id);
    }

    private CreateOrderRequest parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw ApiException.malformedRequest();
        }
        try {
            CreateOrderRequest request = json.readValue(body, CreateOrderRequest.class);
            if (request == null) {
                throw ApiException.malformedRequest();
            }
            return request;
        } catch (JacksonException e) {
            throw ApiException.malformedRequest();
        }
    }

    private CreateOrderRequest validated(CreateOrderRequest request) {
        DirectFieldBindingResult result = new DirectFieldBindingResult(request, "request");
        validator.validate(request, result);
        if (result.hasFieldErrors()) {
            List<FieldViolation> errors = result.getFieldErrors().stream()
                    .map(e -> FieldViolation.ofJavaPath(e.getField(), e.getDefaultMessage()))
                    .toList();
            throw ApiException.validationFailed(errors);
        }
        return request;
    }
}
