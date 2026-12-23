package com.shopmcp.vendor.dto.response;

import com.shopmcp.vendor.entity.VendorStatus;
import java.time.Instant;

public record VendorStatusHistoryResponse(VendorStatus fromStatus, VendorStatus toStatus, String reason,
                                          String changedBy, Instant createdAt) {
}
