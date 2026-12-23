package com.shopmcp.inventory.dto.response;

public record InventoryDto(String productId, String vendorId, int availableQuantity, int reservedQuantity,
                           int lowStockThreshold) {
}
