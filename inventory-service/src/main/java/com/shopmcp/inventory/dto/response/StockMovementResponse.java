package com.shopmcp.inventory.dto.response;

import com.shopmcp.inventory.entity.MovementReferenceType;
import com.shopmcp.inventory.entity.StockMovementType;
import java.time.Instant;

public record StockMovementResponse(String id, String productId, StockMovementType type, int quantityDelta,
                                    int reservedDelta, int availableAfter, int reservedAfter,
                                    MovementReferenceType referenceType, String referenceId, String note,
                                    String performedBy, Instant createdAt) {
}
