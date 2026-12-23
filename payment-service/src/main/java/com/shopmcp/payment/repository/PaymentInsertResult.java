package com.shopmcp.payment.repository;

import com.shopmcp.payment.entity.Payment;

public record PaymentInsertResult(Payment payment, boolean created) {

    public static PaymentInsertResult created(Payment payment) {
        return new PaymentInsertResult(payment, true);
    }

    public static PaymentInsertResult existing(Payment payment) {
        return new PaymentInsertResult(payment, false);
    }
}
