package com.shopmcp.vendor.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record StoreRating(BigDecimal average, int count) {

    public static final StoreRating NONE = new StoreRating(BigDecimal.ZERO, 0);
    private static final int SCALE = 1;

    public StoreRating {
        average = average.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
