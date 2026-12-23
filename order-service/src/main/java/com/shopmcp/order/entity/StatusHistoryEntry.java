package com.shopmcp.order.entity;

import java.time.Instant;

public record StatusHistoryEntry(String id, OrderStatus fromStatus, OrderStatus toStatus, String reason,
                                 String changedBy, ChangedByRole changedByRole, Instant createdAt) {
}
