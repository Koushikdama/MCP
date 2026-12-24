package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.request.CouponRequest;
import com.shopmcp.order.dto.response.CouponResponse;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
public class CouponMapper {

    public Coupon toCoupon(String code, CouponRequest request, Coupon existing, String createdBy, Instant now) {
        return new Coupon(code, request.description(), request.type(), Money.normalize(request.value()),
                normalize(request.maxDiscount()), normalize(request.minSubtotal()), request.startsAt(),
                request.expiresAt(), request.usageLimit(), request.perUserLimit(), request.active(),
                existing == null ? 0 : existing.usedCount(), createdBy, existing == null ? now : existing.createdAt(),
                now);
    }

    public CouponResponse toResponse(Coupon coupon) {
        return new CouponResponse(coupon.code(), coupon.description(), coupon.type(), coupon.value(),
                coupon.maxDiscount(), coupon.minSubtotal(), coupon.startsAt(), coupon.expiresAt(),
                coupon.usageLimit(), coupon.perUserLimit(), coupon.active(), coupon.usedCount(), coupon.createdBy(),
                coupon.createdAt(), coupon.updatedAt());
    }

    private static BigDecimal normalize(BigDecimal amount) {
        return amount == null ? null : Money.normalize(amount);
    }
}
