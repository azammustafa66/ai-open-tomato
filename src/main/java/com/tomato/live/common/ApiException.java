package com.tomato.live.common;

import java.util.Objects;
import org.springframework.http.HttpStatus;

/**
 * A business error with a stable machine-readable {@code code}. Rendered by {@link GlobalProblemHandler}
 * as an RFC 9457 problem: {@code status}, {@code code} and {@code detail} (the message).
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = Objects.requireNonNull(status, "status");
        this.code = Objects.requireNonNull(code, "code");
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
