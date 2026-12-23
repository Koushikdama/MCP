package com.shopmcp.payment.dto.request;

import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.util.Money;
import com.shopmcp.payment.validation.ValidationPatterns;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record ChargePaymentRequest(
        @NotBlank @Pattern(regexp = ValidationPatterns.UUID) String orderId,
        @NotBlank @Pattern(regexp = ValidationPatterns.UUID) String userId,
        @NotNull @Positive
        @Digits(integer = ValidationPatterns.AMOUNT_INTEGER_DIGITS,
                fraction = ValidationPatterns.AMOUNT_FRACTION_DIGITS) BigDecimal amount,
        @NotNull @Pattern(regexp = Money.CURRENCY) String currency,
        @NotNull PaymentMethod method,
        String cardToken,
        String upiId,
        @NotBlank @Size(max = ValidationPatterns.IDEMPOTENCY_KEY_MAX_LENGTH) String idempotencyKey) {

    private static final String REDACTED = "***";

    @Override
    public String toString() {
        return "ChargePaymentRequest[orderId=" + orderId + ", userId=" + userId + ", amount=" + amount
                + ", currency=" + currency + ", method=" + method + ", cardToken=" + REDACTED
                + ", upiId=" + REDACTED + ", idempotencyKey=" + REDACTED + "]";
    }
}
