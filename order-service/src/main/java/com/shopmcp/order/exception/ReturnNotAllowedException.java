package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class ReturnNotAllowedException extends ShopException {

    public static final String CODE = "RETURN_NOT_ALLOWED";

    public ReturnNotAllowedException(String detail) {
        super(CODE, HttpStatus.CONFLICT, "Return not allowed", detail);
    }
}
