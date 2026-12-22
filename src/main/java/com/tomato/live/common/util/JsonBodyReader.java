package com.tomato.live.common.util;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.FieldViolation;
import jakarta.validation.Validator;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns a raw request body into a validated record. Controllers that take the body as bytes (so their own
 * checks run first) use this, and get the same errors as everywhere else: a missing, empty, {@code null} or
 * unparseable body is 400 MALFORMED_REQUEST; a Bean Validation failure is 400 VALIDATION_FAILED with
 * snake_case {@code errors[].field}.
 */
@Component
public class JsonBodyReader {

    private static final String OBJECT_NAME = "request";

    private final ObjectMapper json;
    private final SpringValidatorAdapter validator;

    JsonBodyReader(ObjectMapper json, Validator validator) {
        this.json = json;
        this.validator = new SpringValidatorAdapter(validator);
    }

    public <T> T read(byte[] body, Class<T> type) {
        return validated(parse(body, type));
    }

    private <T> T parse(byte[] body, Class<T> type) {
        if (body == null || body.length == 0) {
            throw ApiException.malformedRequest();
        }
        try {
            T request = json.readValue(body, type);
            if (request == null) {
                throw ApiException.malformedRequest();
            }
            return request;
        } catch (JacksonException e) {
            throw ApiException.malformedRequest();
        }
    }

    private <T> T validated(T request) {
        DirectFieldBindingResult result = new DirectFieldBindingResult(request, OBJECT_NAME);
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
