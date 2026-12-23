package com.tomato.live.common.exception;

import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The one error format for every endpoint: RFC 9457 {@link ProblemDetail} plus {@code code} and, for
 * validation failures, {@code errors[{field, message}]}. Framework errors (404, 405, bad JSON, ...) go
 * through {@link #handleExceptionInternal} so they get the same shape as our own {@link ApiException}s.
 */
@RestControllerAdvice
@Slf4j
class GlobalProblemHandler extends ResponseEntityExceptionHandler {

    static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    static final String MALFORMED_REQUEST = "MALFORMED_REQUEST";
    static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    static final String VALIDATION_DETAIL = "Request validation failed";
    static final String MALFORMED_DETAIL = "Request body is missing or is not valid JSON";
    private static final String CODE = "code";
    private static final String ERRORS = "errors";
    private static final String GENERIC_500_DETAIL = "An unexpected error occurred";

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApiException(ApiException ex, WebRequest request) {
        Map<String, Object> extra = ex.errors().isEmpty() ? Map.of() : Map.of(ERRORS, ex.errors());
        ProblemDetail body = problem(ex.status(), ex.getMessage(), ex.code(), extra);
        HttpHeaders headers = new HttpHeaders();
        if (ex instanceof TooManyRequestsException limited) {
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(limited.retryAfterSeconds()));
        }
        return handleExceptionInternal(ex, body, headers, ex.status(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unhandled exception for {}", requestPath(request), ex);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        ProblemDetail body = problem(status, GENERIC_500_DETAIL, INTERNAL_ERROR, Map.of());
        return handleExceptionInternal(ex, body, new HttpHeaders(), status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> FieldViolation.ofJavaPath(e.getField(), e.getDefaultMessage()))
                .toList();
        return validationProblem(ex, errors, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = ex.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(e -> FieldViolation.ofJavaPath(
                                r.getMethodParameter().getParameterName(), e.getDefaultMessage())))
                .toList();
        return validationProblem(ex, errors, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(status, MALFORMED_DETAIL, MALFORMED_REQUEST, Map.of());
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /** Every path ends here: guarantees {@code code} and {@code instance} on a fresh ProblemDetail. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail source = body instanceof ProblemDetail pd ? pd : ProblemDetail.forStatus(status);
        ProblemDetail normalized = withCodeAndInstance(source, status, requestPath(request));
        return super.handleExceptionInternal(ex, normalized, headers, status, request);
    }

    private ResponseEntity<Object> validationProblem(
            Exception ex, List<FieldViolation> errors, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(status, VALIDATION_DETAIL, VALIDATION_FAILED, Map.of(ERRORS, errors));
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    private static ProblemDetail problem(
            HttpStatusCode status, String detail, String code, Map<String, Object> extra) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setProperty(CODE, code);
        extra.forEach(pd::setProperty);
        return pd;
    }

    /** Copies {@code source} so framework-owned ProblemDetail instances are never mutated. */
    private static ProblemDetail withCodeAndInstance(ProblemDetail source, HttpStatusCode status, String path) {
        String detail = source.getDetail() != null ? source.getDetail() : defaultDetail(status);
        ProblemDetail copy = ProblemDetail.forStatusAndDetail(status, detail);
        copy.setType(source.getType());
        copy.setTitle(source.getTitle());
        copy.setInstance(java.net.URI.create(path));
        if (source.getProperties() != null) {
            source.getProperties().forEach(copy::setProperty);
        }
        if (copy.getProperties() == null || !copy.getProperties().containsKey(CODE)) {
            copy.setProperty(CODE, defaultCode(status));
        }
        return copy;
    }

    private static String defaultDetail(HttpStatusCode status) {
        HttpStatus known = HttpStatus.resolve(status.value());
        return known != null ? known.getReasonPhrase() : "HTTP " + status.value();
    }

    private static String defaultCode(HttpStatusCode status) {
        HttpStatus known = HttpStatus.resolve(status.value());
        if (known == null) {
            return "HTTP_" + status.value();
        }
        return known == HttpStatus.INTERNAL_SERVER_ERROR ? INTERNAL_ERROR : known.name();
    }

    private static String requestPath(WebRequest request) {
        return request instanceof ServletWebRequest servlet ? servlet.getRequest().getRequestURI() : "/";
    }
}
