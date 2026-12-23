package com.shopmcp.order.client.dto;

import com.shopmcp.order.entity.PaymentMethod;
import java.math.BigDecimal;

public record ChargeRequest(String orderId, String userId, BigDecimal amount, String currency, PaymentMethod method,
                            String cardToken, String upiId, String idempotencyKey) {
}
