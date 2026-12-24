package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class PayoutNotFoundException extends ShopException {

    public static final String CODE = "PAYOUT_NOT_FOUND";

    public PayoutNotFoundException(String payoutId) {
        super(CODE, HttpStatus.NOT_FOUND, "Payout not found", "Payout " + payoutId + " was not found.");
    }
}
