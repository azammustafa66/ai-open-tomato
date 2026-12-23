package com.tomato.live.common.exception;

import org.springframework.http.HttpStatus;

/**
 * A 429 {@code RATE_LIMITED}: the caller used up their tokens. {@link GlobalProblemHandler} renders it like
 * any {@link ApiException} and adds a {@code Retry-After} header with {@link #retryAfterSeconds()}.
 */
public class TooManyRequestsException extends ApiException {

    public static final String RATE_LIMITED = "RATE_LIMITED";
    private static final String DETAIL = "Too many requests; retry after %d s";

    private final long retryAfterSeconds;

    public TooManyRequestsException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, RATE_LIMITED, DETAIL.formatted(retryAfterSeconds));
        if (retryAfterSeconds < 1) {
            throw new IllegalArgumentException("retryAfterSeconds must be at least 1");
        }
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /** Whole seconds to wait, at least 1. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
