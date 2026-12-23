package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class InvalidPaymentDetailsException extends ShopException {

    public static final String CODE = "INVALID_PAYMENT_DETAILS";

    public InvalidPaymentDetailsException(String detail) {
        super(CODE, HttpStatus.BAD_REQUEST, "Invalid payment details", detail);
    }
}
