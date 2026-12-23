package com.shopmcp.payment.client.dto;

import com.shopmcp.payment.entity.PaymentMethod;
import java.math.BigDecimal;

public record ChargeCommand(
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        PaymentMethod method,
        String cardToken,
        String upiId) {

    private static final String REDACTED = "***";

    @Override
    public String toString() {
        return "ChargeCommand[amount=" + amount + ", currency=" + currency + ", method=" + method
                + ", cardToken=" + REDACTED + ", upiId=" + REDACTED + "]";
    }
}
