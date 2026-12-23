package com.shopmcp.product.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

public record AvailabilityResponse(
        @JsonInclude(JsonInclude.Include.ALWAYS) Integer availableQuantity,
        @JsonInclude(JsonInclude.Include.ALWAYS) Boolean inStock) {

    public static AvailabilityResponse unknown() {
        return new AvailabilityResponse(null, null);
    }

    public static AvailabilityResponse none() {
        return new AvailabilityResponse(0, Boolean.FALSE);
    }
}
