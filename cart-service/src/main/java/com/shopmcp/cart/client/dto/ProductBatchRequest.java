package com.shopmcp.cart.client.dto;

import java.util.List;

public record ProductBatchRequest(List<String> productIds) {

    public ProductBatchRequest {
        productIds = List.copyOf(productIds);
    }
}
