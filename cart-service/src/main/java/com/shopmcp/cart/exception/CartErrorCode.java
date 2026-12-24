package com.shopmcp.cart.exception;

import org.springframework.http.HttpStatus;

public enum CartErrorCode {

    CART_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "Cart item not found"),
    CART_LIMIT_REACHED(HttpStatus.CONFLICT, "Cart limit reached"),
    MAX_QUANTITY_EXCEEDED(HttpStatus.BAD_REQUEST, "Maximum quantity exceeded"),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Product not found"),
    PRODUCT_NOT_PURCHASABLE(HttpStatus.CONFLICT, "Product not purchasable"),
    OWN_PRODUCT(HttpStatus.CONFLICT, "Own product"),
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "Insufficient stock");

    private final HttpStatus status;
    private final String title;

    CartErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
