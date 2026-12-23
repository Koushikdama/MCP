package com.shopmcp.product.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record VendorSummaryDto(String id, String userId, String storeName, String status) {

    public static final String APPROVED = "APPROVED";

    public boolean isApproved() {
        return APPROVED.equals(status);
    }
}
