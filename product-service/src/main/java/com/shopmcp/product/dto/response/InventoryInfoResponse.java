package com.shopmcp.product.dto.response;

public record InventoryInfoResponse(int availableQuantity, int reservedQuantity, int lowStockThreshold) {
}
