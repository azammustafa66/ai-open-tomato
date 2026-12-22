package com.tomato.live.common.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Amounts travel as decimal currency units in JSON and as integer cents in the database. */
public final class Money {

    private static final int SCALE = 2;

    private Money() {
    }

    /** Exact: throws ArithmeticException for more than two decimals (rejected earlier by validation). */
    public static long toCents(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY).unscaledValue().longValueExact();
    }

    public static BigDecimal fromCents(long cents) {
        return BigDecimal.valueOf(cents, SCALE);
    }
}
