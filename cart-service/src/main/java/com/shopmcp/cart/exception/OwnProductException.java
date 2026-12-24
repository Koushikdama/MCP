package com.shopmcp.cart.exception;

public class OwnProductException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.OWN_PRODUCT;

    public OwnProductException(String productName) {
        super(CODE.name(), CODE.status(), CODE.title(),
                "'" + productName + "' is sold by your own store. You cannot buy your own products.");
    }
}
