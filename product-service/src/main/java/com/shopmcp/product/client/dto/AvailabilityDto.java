package com.shopmcp.product.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AvailabilityDto(String productId, Integer availableQuantity, Boolean inStock) {
}
