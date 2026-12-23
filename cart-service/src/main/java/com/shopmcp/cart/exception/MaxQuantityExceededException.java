package com.shopmcp.cart.exception;

public class MaxQuantityExceededException extends ShopException {

    private static final CartErrorCode CODE = CartErrorCode.MAX_QUANTITY_EXCEEDED;

    private MaxQuantityExceededException(String detail) {
        super(CODE.name(), CODE.status(), CODE.title(), detail);
    }

    public static MaxQuantityExceededException alreadyInCart(int existingQuantity, int maxQuantity) {
        if (existingQuantity <= 0) {
            return limit(maxQuantity);
        }
        return new MaxQuantityExceededException("You already have " + existingQuantity
                + " of this product in your cart. The maximum is " + maxQuantity + " per product.");
    }

    public static MaxQuantityExceededException limit(int maxQuantity) {
        return new MaxQuantityExceededException("The maximum is " + maxQuantity + " per product.");
    }
}
