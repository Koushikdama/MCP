package com.shopmcp.order.client.dto;

import com.shopmcp.order.entity.PaymentMethod;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import java.math.BigDecimal;
import java.time.Instant;

public record PaymentDto(String id, String orderId, String userId, BigDecimal amount, String currency,
                         PaymentMethod method, PaymentStatusSnapshot status, String failureCode, String failureReason,
                         String providerReference, Instant createdAt) {
}
