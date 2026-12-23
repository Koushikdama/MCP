package com.shopmcp.payment.repository;

import com.shopmcp.payment.entity.Payment;

public sealed interface RefundWriteResult {

    record Recorded(Payment payment) implements RefundWriteResult {
    }

    record Replayed(String paymentId) implements RefundWriteResult {
    }

    record Rejected(Payment payment) implements RefundWriteResult {
    }
}
