package com.shopmcp.product.client.dto;

public record CreateInventoryRequestDto(String productId, String vendorId, int initialQuantity,
                                        int lowStockThreshold) {
}
