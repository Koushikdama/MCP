package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.ReturnReason;
import com.shopmcp.order.entity.ReturnStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record ReturnResponse(String id, String orderId, String orderNumber, String itemId, String userId,
                             String vendorId, String productId, String productName, int quantity,
                             ReturnReason reason, String comment, ReturnStatus status, BigDecimal refundAmount,
                             String currency, boolean restock, String decisionNote, String decidedBy,
                             ChangedByRole decidedByRole, Instant requestedAt, Instant decidedAt,
                             Instant completedAt) {
}
