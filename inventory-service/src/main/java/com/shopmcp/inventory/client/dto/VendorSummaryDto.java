package com.shopmcp.inventory.client.dto;

public record VendorSummaryDto(String id, String userId, String storeName, String status) {

    public static final String APPROVED = "APPROVED";

    public boolean isApproved() {
        return APPROVED.equals(status);
    }
}
