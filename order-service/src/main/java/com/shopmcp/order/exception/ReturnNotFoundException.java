package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class ReturnNotFoundException extends ShopException {

    public static final String CODE = "RETURN_NOT_FOUND";

    public ReturnNotFoundException(String returnId) {
        super(CODE, HttpStatus.NOT_FOUND, "Return not found", "Return " + returnId + " was not found.");
    }
}
