package com.shopmcp.cart.exception;

public class CartItemNotFoundException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.CART_ITEM_NOT_FOUND;

    public CartItemNotFoundException(String productId) {
        super(CODE.name(), CODE.status(), CODE.title(), "Product " + productId + " is not in your cart.");
    }
}
