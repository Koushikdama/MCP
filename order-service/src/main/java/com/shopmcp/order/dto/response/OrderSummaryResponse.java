package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record OrderSummaryResponse(String id, String orderNumber, String userId, OrderStatus status,
                                   CancellationReason cancellationReason, BigDecimal totalAmount, String currency,
                                   int itemCount, String firstItemName, String firstItemImageUrl, Instant expiresAt,
                                   Instant createdAt, Instant updatedAt) {
}
