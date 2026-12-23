package com.shopmcp.payment.exception;

import org.springframework.http.HttpStatus;

public class PaymentNotFoundException extends ShopException {

    public static final String CODE = "PAYMENT_NOT_FOUND";
    private static final String TITLE = "Payment not found";

    public PaymentNotFoundException(String paymentId) {
        super(CODE, HttpStatus.NOT_FOUND, TITLE, "Payment " + paymentId + " was not found.");
    }
}
