package com.shopmcp.vendor.dto.response;

import com.shopmcp.vendor.entity.VendorStatus;

public record VendorSummaryResponse(String id, String userId, String storeName, VendorStatus status) {
}
