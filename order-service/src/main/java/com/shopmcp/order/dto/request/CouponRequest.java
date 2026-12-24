package com.shopmcp.order.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.shopmcp.order.entity.CouponType;
import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

public record CouponRequest(
        @Pattern(regexp = RequestPatterns.COUPON_CODE, message = RequestPatterns.COUPON_CODE_MESSAGE)
        String code,
        @Size(max = 200) String description,
        @NotNull CouponType type,
        @NotNull @Positive @Digits(integer = 8, fraction = 2) BigDecimal value,
        @Positive @Digits(integer = 8, fraction = 2) BigDecimal maxDiscount,
        @Positive @Digits(integer = 8, fraction = 2) BigDecimal minSubtotal,
        Instant startsAt,
        @NotNull Instant expiresAt,
        @Min(1) @Max(1_000_000) Integer usageLimit,
        @Min(1) @Max(1_000) Integer perUserLimit,
        Boolean active) {

    private static final BigDecimal MAX_PERCENT = BigDecimal.valueOf(100);

    public CouponRequest {
        perUserLimit = perUserLimit == null ? 1 : perUserLimit;
        active = active == null || active;
    }

    @JsonIgnore
    @AssertTrue(message = "value must not exceed 100 for a PERCENT coupon")
    public boolean isPercentValid() {
        return type != CouponType.PERCENT || value == null || value.compareTo(MAX_PERCENT) <= 0;
    }

    @JsonIgnore
    @AssertTrue(message = "expiresAt must be after startsAt")
    public boolean isPeriodValid() {
        return startsAt == null || expiresAt == null || startsAt.isBefore(expiresAt);
    }
}
