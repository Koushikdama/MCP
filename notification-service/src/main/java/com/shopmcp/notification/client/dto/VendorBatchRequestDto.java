package com.shopmcp.notification.client.dto;

import java.util.List;

public record VendorBatchRequestDto(List<String> vendorIds) {

    public VendorBatchRequestDto {
        vendorIds = List.copyOf(vendorIds);
    }
}
