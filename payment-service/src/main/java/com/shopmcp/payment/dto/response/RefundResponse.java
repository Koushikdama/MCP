package com.shopmcp.payment.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

public record RefundResponse(
        String id,
        BigDecimal amount,
        String reason,
        String providerReference,
        Instant createdAt) {
}
