package com.shopmcp.inventory.mapper;

import com.shopmcp.inventory.dto.response.StockMovementResponse;
import com.shopmcp.inventory.entity.StockMovement;

public final class StockMovementMapper {

    private StockMovementMapper() {
    }

    public static StockMovementResponse toResponse(StockMovement movement) {
        return new StockMovementResponse(movement.id(), movement.productId(), movement.type(),
                movement.quantityDelta(), movement.reservedDelta(), movement.availableAfter(),
                movement.reservedAfter(), movement.referenceType(), movement.referenceId(), movement.note(),
                movement.performedBy(), movement.createdAt());
    }
}
