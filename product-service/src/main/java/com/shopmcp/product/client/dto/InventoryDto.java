package com.shopmcp.product.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record InventoryDto(String productId, String vendorId, int availableQuantity, int reservedQuantity,
                           int lowStockThreshold) {

    public static InventoryDto created(CreateInventoryRequestDto request) {
        return new InventoryDto(request.productId(), request.vendorId(), request.initialQuantity(), 0,
                request.lowStockThreshold());
    }
}
