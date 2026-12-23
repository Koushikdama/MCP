package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class CartEmptyException extends ShopException {

    public static final String CODE = "CART_EMPTY";

    public CartEmptyException() {
        super(CODE, HttpStatus.CONFLICT, "Cart is empty", "Your cart has no items to check out.");
    }
}
