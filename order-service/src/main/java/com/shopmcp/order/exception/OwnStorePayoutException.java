package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class OwnStorePayoutException extends ShopException {

    public static final String CODE = "CANNOT_PAY_OWN_STORE";

    public OwnStorePayoutException() {
        super(CODE, HttpStatus.CONFLICT, "Cannot pay own store",
                "You cannot record a payout for your own store. Ask another admin.");
    }
}
