package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class AddressNotFoundException extends ShopException {

    public static final String CODE = "ADDRESS_NOT_FOUND";

    public AddressNotFoundException(String addressId) {
        super(CODE, HttpStatus.NOT_FOUND, "Address not found", "Address " + addressId + " was not found.");
    }
}
