package com.shopmcp.payment.entity;

import java.math.BigDecimal;
import java.time.Instant;

public record Refund(
        String id,
        String paymentId,
        BigDecimal amount,
        String reason,
        String idempotencyKey,
        String providerReference,
        Instant createdAt) {
}
