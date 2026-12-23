package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.OrderStatus;
import java.time.Instant;

public record StatusHistoryResponse(OrderStatus fromStatus, OrderStatus toStatus, String reason, String changedBy,
                                    ChangedByRole changedByRole, Instant createdAt) {
}
