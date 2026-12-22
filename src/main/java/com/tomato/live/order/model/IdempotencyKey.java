package com.tomato.live.order.model;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import java.util.List;
import org.springframework.http.HttpStatus;

/** The {@code Idempotency-Key} header of POST /api/orders: 1-255 printable ASCII characters, used as sent. */
public record IdempotencyKey(String value) {

    public static final String HEADER = "Idempotency-Key";
    private static final int MAX_LENGTH = 255;
    private static final char FIRST_PRINTABLE = 0x20;
    private static final char LAST_PRINTABLE = 0x7E;

    /** 400 IDEMPOTENCY_KEY_REQUIRED when absent or blank; 400 VALIDATION_FAILED when too long or not printable ASCII. */
    public static IdempotencyKey parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                    "The " + HEADER + " header is required");
        }
        if (raw.length() > MAX_LENGTH || !raw.chars().allMatch(c -> c >= FIRST_PRINTABLE && c <= LAST_PRINTABLE)) {
            throw ApiException.validationFailed(List.of(new FieldViolation(HEADER,
                    "must be 1-" + MAX_LENGTH + " printable ASCII characters")));
        }
        return new IdempotencyKey(raw);
    }
}
