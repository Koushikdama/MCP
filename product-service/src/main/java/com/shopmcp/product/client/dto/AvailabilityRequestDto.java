package com.shopmcp.product.client.dto;

import java.util.List;

public record AvailabilityRequestDto(List<String> productIds) {

    public AvailabilityRequestDto {
        productIds = List.copyOf(productIds);
    }
}
