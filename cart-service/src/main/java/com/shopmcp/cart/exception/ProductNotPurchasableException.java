package com.shopmcp.cart.exception;

public class ProductNotPurchasableException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.PRODUCT_NOT_PURCHASABLE;

    public ProductNotPurchasableException(String productName) {
        super(CODE.name(), CODE.status(), CODE.title(), "'" + productName + "' cannot be purchased right now.");
    }
}
