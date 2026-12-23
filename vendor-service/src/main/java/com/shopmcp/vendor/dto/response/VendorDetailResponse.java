package com.shopmcp.vendor.dto.response;

import com.shopmcp.vendor.entity.VendorStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record VendorDetailResponse(String id, String storeName, String slug, String description, String city,
                                   String state, BigDecimal ratingAverage, int ratingCount, Instant memberSince,
                                   String userId, String businessEmail, String businessPhone, String gstin,
                                   PickupAddressResponse pickupAddress, VendorStatus status, String rejectionReason,
                                   String suspensionReason, Instant approvedAt, String approvedBy, Instant createdAt,
                                   Instant updatedAt, List<VendorStatusHistoryResponse> statusHistory) {
}
