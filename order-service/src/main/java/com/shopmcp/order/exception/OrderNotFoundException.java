package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class OrderNotFoundException extends ShopException {

    public static final String CODE = "ORDER_NOT_FOUND";

    public OrderNotFoundException(String orderId) {
        super(CODE, HttpStatus.NOT_FOUND, "Order not found", "Order " + orderId + " was not found.");
    }
}
