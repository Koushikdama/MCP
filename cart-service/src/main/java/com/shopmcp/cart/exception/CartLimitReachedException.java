package com.shopmcp.cart.exception;

public class CartLimitReachedException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.CART_LIMIT_REACHED;

    public CartLimitReachedException(int maxLines) {
        super(CODE.name(), CODE.status(), CODE.title(),
                "Your cart already has " + maxLines + " products. Remove one before adding another.");
    }
}
