package com.shopmcp.payment.dto.response;

import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record PaymentDto(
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
        Instant createdAt) {
}
