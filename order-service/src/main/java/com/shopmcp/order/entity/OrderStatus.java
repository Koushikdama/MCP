package com.shopmcp.order.entity;

public enum OrderStatus {

    PENDING_PAYMENT,
    PAYMENT_FAILED,
    CONFIRMED,
    PARTIALLY_SHIPPED,
    SHIPPED,
    DELIVERED,
    CANCELLED
}
