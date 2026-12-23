package com.shopmcp.payment.entity;

import java.math.BigDecimal;
import java.time.Instant;

public record Payment(
        String id,
        String orderId,
        String userId,
        BigDecimal amount,
        String currency,
        PaymentMethod method,
        PaymentStatus status,
        PaymentFailureCode failureCode,
        String failureReason,
        String providerReference,
        CardBrand cardBrand,
        String cardLast4,
        String upiIdMasked,
        String idempotencyKey,
        BigDecimal refundedAmount,
        Instant refundedAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public BigDecimal refundableAmount() {
        return amount.subtract(refundedAmount);
    }

    public boolean isFullyRefundableBy(BigDecimal refund) {
        return status.canRefund() && refundableAmount().compareTo(refund) == 0;
    }

    public Payment refunded(BigDecimal refund, Instant at) {
        return new Payment(id, orderId, userId, amount, currency, method, PaymentStatus.REFUNDED, failureCode,
                failureReason, providerReference, cardBrand, cardLast4, upiIdMasked, idempotencyKey,
                refundedAmount.add(refund), at, createdAt, at, version + 1);
    }
}
