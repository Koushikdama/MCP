package com.shopmcp.payment.exception;

import com.shopmcp.payment.entity.PaymentMethod;
import org.springframework.http.HttpStatus;

public class InvalidPaymentDetailsException extends ShopException {

    public static final String CODE = "INVALID_PAYMENT_DETAILS";
    private static final String TITLE = "Invalid payment details";
    private static final String CARD_DETAIL = "A valid cardToken is required for CARD payments.";
    private static final String UPI_DETAIL = "A valid upiId is required for UPI payments.";

    public InvalidPaymentDetailsException(PaymentMethod method) {
        super(CODE, HttpStatus.BAD_REQUEST, TITLE, method == PaymentMethod.CARD ? CARD_DETAIL : UPI_DETAIL);
    }
}
