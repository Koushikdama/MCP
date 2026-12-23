package com.shopmcp.payment.client.dto;

import java.math.BigDecimal;

public record RefundCommand(
        String idempotencyKey,
        String paymentProviderReference,
        BigDecimal amount,
        String reason) {
}
