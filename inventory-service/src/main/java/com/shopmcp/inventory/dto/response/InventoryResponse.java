package com.shopmcp.inventory.dto.response;

import java.time.Instant;

public record InventoryResponse(String productId, String vendorId, int availableQuantity, int reservedQuantity,
                                int lowStockThreshold, boolean lowStock, Instant updatedAt) {
}
