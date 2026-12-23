package com.shopmcp.payment.dto.request;

import com.shopmcp.payment.validation.ValidationPatterns;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record RefundPaymentRequest(
        @NotNull @Positive
        @Digits(integer = ValidationPatterns.AMOUNT_INTEGER_DIGITS,
                fraction = ValidationPatterns.AMOUNT_FRACTION_DIGITS) BigDecimal amount,
        @NotBlank @Size(max = ValidationPatterns.REASON_MAX_LENGTH) String reason,
        @NotBlank @Size(max = ValidationPatterns.IDEMPOTENCY_KEY_MAX_LENGTH) String idempotencyKey) {
}
