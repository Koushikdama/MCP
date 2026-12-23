package com.shopmcp.order.entity;

public enum CancellationReason {

    USER_REQUESTED,
    ADMIN_CANCELLED,
    PAYMENT_TIMEOUT,
    OUT_OF_STOCK
}
