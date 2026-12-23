package com.shopmcp.order.exception;

public class OrderNumberCollisionException extends ShopException {

    public OrderNumberCollisionException(String orderNumber) {
        super(ErrorCode.INTERNAL_ERROR, "Order number " + orderNumber + " is already in use.");
    }
}
