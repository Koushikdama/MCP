package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class NothingToPayException extends ShopException {

    public static final String CODE = "NOTHING_TO_PAY";

    public NothingToPayException(String vendorId) {
        super(CODE, HttpStatus.CONFLICT, "Nothing to pay", "Vendor " + vendorId + " has no earnings ready for payout.");
    }
}
