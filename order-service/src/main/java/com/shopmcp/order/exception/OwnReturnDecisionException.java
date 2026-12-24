package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class OwnReturnDecisionException extends ShopException {

    public static final String CODE = "CANNOT_DECIDE_OWN_RETURN";

    public OwnReturnDecisionException() {
        super(CODE, HttpStatus.CONFLICT, "Cannot decide own return",
                "You cannot decide your own return. Ask another admin.");
    }
}
