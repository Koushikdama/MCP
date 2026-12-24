package com.shopmcp.order.service;

import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.exception.CouponNotApplicableException;
import java.math.BigDecimal;
import java.time.Instant;

public record AppliedCoupon(Coupon coupon, long usedByCustomer) {

    public BigDecimal requireDiscount(BigDecimal subtotal, Instant now) {
        coupon.rejection(subtotal, usedByCustomer, now).ifPresent(rejection -> {
            throw new CouponNotApplicableException(rejection);
        });
        return coupon.discountFor(subtotal);
    }
}
