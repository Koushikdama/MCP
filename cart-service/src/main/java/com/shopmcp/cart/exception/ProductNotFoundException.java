package com.shopmcp.cart.exception;

public class ProductNotFoundException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.PRODUCT_NOT_FOUND;

    public ProductNotFoundException(String productId) {
        super(CODE.name(), CODE.status(), CODE.title(), "Product " + productId + " was not found.");
    }
}
