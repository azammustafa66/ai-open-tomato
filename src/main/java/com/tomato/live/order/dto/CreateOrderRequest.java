package com.tomato.live.order.dto;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import com.tomato.live.common.model.LatLng;
import com.tomato.live.common.model.Money;
import com.tomato.live.order.model.NewOrder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Body of POST /api/orders. Send {@code items}, {@code total}, or both; with both, {@code total} must equal
 * the sum of {@code quantity * price}. Amounts are in currency units with at most two decimals.
 */
public record CreateOrderRequest(
        @NotNull UUID restaurantId,
        @Size(min = 1, max = MAX_ITEMS) List<@NotNull @Valid Item> items,
        @Positive @Digits(integer = 6, fraction = 2) @DecimalMax(MAX_TOTAL) BigDecimal total,
        @Valid LatLng delivery) {

    static final int MAX_ITEMS = 50;
    static final String MAX_TOTAL = "100000.00";
    private static final long MAX_TOTAL_CENTS = Money.toCents(new BigDecimal(MAX_TOTAL));

    public record Item(
            @NotBlank @Size(max = 120) String name,
            @NotNull @Min(1) @Max(100) Integer quantity,
            @NotNull @Positive @Digits(integer = 6, fraction = 2) BigDecimal price) {
    }

    /**
     * The canonical order, after the checks Bean Validation cannot express. Call only on a request that
     * passed Bean Validation. Throws 400 VALIDATION_FAILED for a missing amount or a total that does not
     * match its items.
     */
    public NewOrder toNewOrder() {
        List<NewOrder.Item> lines = items == null ? List.of() : items.stream()
                .map(i -> new NewOrder.Item(i.name(), i.quantity(), Money.toCents(i.price())))
                .toList();
        long totalCents = lines.isEmpty() ? requireTotal() : itemsTotal(lines);
        return NewOrder.of(restaurantId, lines, totalCents, delivery == null ? null : delivery.toGeoPoint());
    }

    private long requireTotal() {
        if (total == null) {
            throw invalid("items", "send items, total, or both");
        }
        return Money.toCents(total);
    }

    private long itemsTotal(List<NewOrder.Item> lines) {
        long sum = 0;
        for (NewOrder.Item line : lines) {
            sum = Math.addExact(sum, Math.multiplyExact(line.priceCents(), line.quantity()));
        }
        if (sum > MAX_TOTAL_CENTS) {
            throw invalid("total", "items add up to more than " + MAX_TOTAL);
        }
        if (total != null && Money.toCents(total) != sum) {
            throw invalid("total", "must equal the sum of quantity * price (" + Money.fromCents(sum) + ")");
        }
        return sum;
    }

    private static ApiException invalid(String field, String message) {
        return ApiException.validationFailed(List.of(new FieldViolation(field, message)));
    }
}
