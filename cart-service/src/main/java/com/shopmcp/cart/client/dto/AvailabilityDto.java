package com.shopmcp.cart.client.dto;

public record AvailabilityDto(String productId, int availableQuantity, boolean inStock) {
}
