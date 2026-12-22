package com.tomato.live.common.exception;

/** One entry of a problem's {@code errors[]}: the JSON field name (snake_case) and what is wrong with it. */
public record FieldViolation(String field, String message) {

    /** {@code items[0].unitPrice} becomes {@code items[0].unit_price}, matching the JSON the client sent. */
    public static FieldViolation ofJavaPath(String javaPath, String message) {
        return new FieldViolation(javaPath.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(), message);
    }
}
