package com.tomato.live.common;

import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;

/**
 * A business error with a stable machine-readable {@code code}. Rendered by {@link GlobalProblemHandler}
 * as an RFC 9457 problem: {@code status}, {@code code}, {@code detail} (the message) and, when present,
 * {@code errors[{field, message}]}.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<FieldViolation> errors;

    public ApiException(HttpStatus status, String code, String detail) {
        this(status, code, detail, List.of());
    }

    public ApiException(HttpStatus status, String code, String detail, List<FieldViolation> errors) {
        super(detail);
        this.status = Objects.requireNonNull(status, "status");
        this.code = Objects.requireNonNull(code, "code");
        this.errors = List.copyOf(errors);
    }

    /** A 400 {@code VALIDATION_FAILED} for checks Bean Validation cannot express, in the same shape. */
    public static ApiException validationFailed(List<FieldViolation> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, GlobalProblemHandler.VALIDATION_FAILED,
                GlobalProblemHandler.VALIDATION_DETAIL, errors);
    }

    /** The 400 {@code MALFORMED_REQUEST} the framework gives unreadable JSON, for bodies parsed by hand. */
    public static ApiException malformedRequest() {
        return new ApiException(HttpStatus.BAD_REQUEST, GlobalProblemHandler.MALFORMED_REQUEST,
                GlobalProblemHandler.MALFORMED_DETAIL);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldViolation> errors() {
        return errors;
    }
}
