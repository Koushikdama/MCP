package com.shopmcp.cart.client.dto;

import java.util.List;

public record AvailabilityRequest(List<String> productIds) {

    public AvailabilityRequest {
        productIds = List.copyOf(productIds);
    }
}
