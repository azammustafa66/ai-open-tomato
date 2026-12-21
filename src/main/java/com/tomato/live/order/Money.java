package com.tomato.live.order;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Amounts travel as decimal currency units in JSON and as integer cents in the database. */
final class Money {

    private static final int SCALE = 2;

    private Money() {
    }

    /** Exact: throws ArithmeticException for more than two decimals (rejected earlier by validation). */
    static long toCents(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY).unscaledValue().longValueExact();
    }

    static BigDecimal fromCents(long cents) {
        return BigDecimal.valueOf(cents, SCALE);
    }
}
