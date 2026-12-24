package com.shopmcp.product.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record ProductRating(long sum, long count) {

    public static final ProductRating NONE = new ProductRating(0L, 0L);
    private static final int SCALE = 1;

    public BigDecimal average() {
        return count == 0
                ? BigDecimal.ZERO.setScale(SCALE)
                : BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
    }

    public ProductRating plus(ProductRating other) {
        return new ProductRating(sum + other.sum, count + other.count);
    }

    public ProductRating minus(ProductRating other) {
        return new ProductRating(sum - other.sum, count - other.count);
    }
}
