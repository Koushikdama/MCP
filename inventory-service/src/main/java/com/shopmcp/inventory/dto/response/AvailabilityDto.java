package com.shopmcp.inventory.dto.response;

public record AvailabilityDto(String productId, int availableQuantity, boolean inStock) {
}
