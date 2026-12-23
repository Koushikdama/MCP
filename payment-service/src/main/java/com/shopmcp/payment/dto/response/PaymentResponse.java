package com.shopmcp.payment.dto.response;

import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record PaymentResponse(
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
        BigDecimal refundedAmount,
        Instant refundedAt,
        List<RefundResponse> refunds,
        Instant createdAt,
        Instant updatedAt) {

    public PaymentResponse {
        refunds = List.copyOf(refunds);
    }
}
