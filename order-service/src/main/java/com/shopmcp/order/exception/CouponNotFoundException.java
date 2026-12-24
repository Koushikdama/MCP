package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class CouponNotFoundException extends ShopException {

    public static final String CODE = "COUPON_NOT_FOUND";

    public CouponNotFoundException(String code) {
        super(CODE, HttpStatus.NOT_FOUND, "Coupon not found", "Coupon " + code + " was not found.");
    }
}
