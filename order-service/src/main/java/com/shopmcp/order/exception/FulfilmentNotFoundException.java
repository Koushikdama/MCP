package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class FulfilmentNotFoundException extends ShopException {

    public static final String CODE = "FULFILMENT_NOT_FOUND";

    public FulfilmentNotFoundException(String fulfilmentId) {
        super(CODE, HttpStatus.NOT_FOUND, "Fulfilment not found", "Fulfilment " + fulfilmentId + " was not found.");
    }
}
