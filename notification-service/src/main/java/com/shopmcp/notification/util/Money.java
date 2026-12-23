package com.shopmcp.notification.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Money {

    public static final String CURRENCY = "INR";
    public static final int SCALE = 2;

    private Money() {
    }

    public static long toMinorUnits(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY).movePointRight(SCALE).longValueExact();
    }

    public static BigDecimal fromMinorUnits(long minorUnits) {
        return BigDecimal.valueOf(minorUnits, SCALE);
    }

    public static BigDecimal normalize(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
