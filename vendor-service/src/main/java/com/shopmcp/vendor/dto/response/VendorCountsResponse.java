package com.shopmcp.vendor.dto.response;

public record VendorCountsResponse(long total, long pending, long approved, long rejected, long suspended,
                                   long appliedInPeriod) {
}
