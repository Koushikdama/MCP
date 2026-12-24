package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.CouponType;
import java.math.BigDecimal;
import java.time.Instant;

public record CouponResponse(String code, String description, CouponType type, BigDecimal value,
                             BigDecimal maxDiscount, BigDecimal minSubtotal, Instant startsAt, Instant expiresAt,
                             Integer usageLimit, int perUserLimit, boolean active, long usedCount, String createdBy,
                             Instant createdAt, Instant updatedAt) {
}
