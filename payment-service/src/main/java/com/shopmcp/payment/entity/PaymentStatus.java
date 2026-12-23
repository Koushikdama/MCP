package com.shopmcp.payment.entity;

public enum PaymentStatus {
    SUCCEEDED,
    FAILED,
    REFUNDED;

    public boolean canRefund() {
        return this == SUCCEEDED;
    }
}
