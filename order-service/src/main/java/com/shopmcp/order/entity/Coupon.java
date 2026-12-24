package com.shopmcp.order.entity;

import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Optional;

public record Coupon(String code, String description, CouponType type, BigDecimal value, BigDecimal maxDiscount,
                     BigDecimal minSubtotal, Instant startsAt, Instant expiresAt, Integer usageLimit,
                     int perUserLimit, boolean active, long usedCount, String createdBy, Instant createdAt,
                     Instant updatedAt) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal LOWEST_PAYABLE = Money.normalize(BigDecimal.ONE);

    public Optional<CouponRejection> rejection(BigDecimal subtotal, long usedByCustomer, Instant now) {
        if (!active) {
            return Optional.of(CouponRejection.INACTIVE);
        }
        if (startsAt != null && now.isBefore(startsAt)) {
            return Optional.of(CouponRejection.NOT_STARTED);
        }
        if (!now.isBefore(expiresAt)) {
            return Optional.of(CouponRejection.EXPIRED);
        }
        if (usageLimit != null && usedCount >= usageLimit) {
            return Optional.of(CouponRejection.USED_UP);
        }
        if (usedByCustomer >= perUserLimit) {
            return Optional.of(CouponRejection.ALREADY_USED);
        }
        if (minSubtotal != null && subtotal.compareTo(minSubtotal) < 0) {
            return Optional.of(CouponRejection.MINIMUM_NOT_REACHED);
        }
        return Optional.empty();
    }

    public BigDecimal discountFor(BigDecimal subtotal) {
        BigDecimal discount = type == CouponType.PERCENT
                ? subtotal.multiply(value).divide(HUNDRED, Money.SCALE, RoundingMode.HALF_UP)
                : value;
        if (maxDiscount != null) {
            discount = discount.min(maxDiscount);
        }
        return Money.normalize(discount.min(subtotal.subtract(LOWEST_PAYABLE)).max(BigDecimal.ZERO));
    }
}
