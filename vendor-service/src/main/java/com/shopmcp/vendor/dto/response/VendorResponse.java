package com.shopmcp.vendor.dto.response;

import com.shopmcp.vendor.entity.VendorStatus;
import java.time.Instant;

public record VendorResponse(String id, String userId, String storeName, String slug, String description,
                             String businessEmail, String businessPhone, String gstin,
                             PickupAddressResponse pickupAddress, VendorStatus status, String rejectionReason,
                             String suspensionReason, Instant approvedAt, Instant createdAt, Instant updatedAt) {
}
