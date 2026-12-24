package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class CouponAlreadyExistsException extends ShopException {

    public static final String CODE = "COUPON_ALREADY_EXISTS";

    public CouponAlreadyExistsException(String code) {
        super(CODE, HttpStatus.CONFLICT, "Coupon already exists", "Coupon " + code + " already exists.");
    }
}
