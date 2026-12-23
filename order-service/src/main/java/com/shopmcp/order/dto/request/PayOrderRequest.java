package com.shopmcp.order.dto.request;

import com.shopmcp.order.entity.PaymentMethod;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PayOrderRequest(
        @NotNull PaymentMethod method,
        @Size(max = 64) String cardToken,
        @Size(max = 321) String upiId) {
}
