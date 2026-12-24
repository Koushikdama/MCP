package com.shopmcp.inventory.entity;

import com.shopmcp.inventory.util.Ids;
import java.time.Instant;

public record StockMovement(String id, String productId, String vendorId, StockMovementType type, int quantityDelta,
                            int reservedDelta, int availableAfter, int reservedAfter,
                            MovementReferenceType referenceType, String referenceId, String note, String performedBy,
                            Instant createdAt) {

    private static final String KEY_SEPARATOR = "_";

    public static StockMovement of(InventoryItem after, StockMovementType type, int quantityDelta,
                                   int reservedDelta, MovementReference reference, String note,
                                   String performedBy) {
        String id = reference.isKeyed() ? keyOf(reference.key(), after.productId(), type) : Ids.newId();
        return new StockMovement(id, after.productId(), after.vendorId(), type, quantityDelta, reservedDelta,
                after.availableQuantity(), after.reservedQuantity(), reference.type(), reference.id(), note,
                performedBy, after.updatedAt());
    }

    public static String keyOf(String referenceId, String productId, StockMovementType type) {
        return referenceId + KEY_SEPARATOR + productId + KEY_SEPARATOR + type.name();
    }
}
