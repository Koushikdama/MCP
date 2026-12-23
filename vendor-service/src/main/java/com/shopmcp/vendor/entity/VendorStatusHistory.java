package com.shopmcp.vendor.entity;

import com.shopmcp.vendor.util.Ids;
import java.time.Instant;

public record VendorStatusHistory(String id, String vendorId, VendorStatus fromStatus, VendorStatus toStatus,
                                  String reason, String changedBy, Instant createdAt) {

    public static VendorStatusHistory of(String vendorId, VendorStatus fromStatus, VendorStatus toStatus,
                                         String reason, String changedBy, Instant createdAt) {
        return new VendorStatusHistory(Ids.newId(), vendorId, fromStatus, toStatus, reason, changedBy, createdAt);
    }
}
