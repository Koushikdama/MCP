package com.shopmcp.vendor.repository;

import com.shopmcp.vendor.entity.VendorStatus;
import java.time.Instant;
import java.util.Optional;

public record VendorSearch(Optional<VendorStatus> status, Optional<String> searchToken, VendorSortField sortField,
                           boolean descending, Instant createdFrom, Instant createdTo) {

    public VendorSearch(Optional<VendorStatus> status, Optional<String> searchToken, VendorSortField sortField,
                        boolean descending) {
        this(status, searchToken, sortField, descending, null, null);
    }

    public static VendorSearch approvedByStoreName(Optional<String> searchToken) {
        return new VendorSearch(Optional.of(VendorStatus.APPROVED), searchToken, VendorSortField.STORE_NAME, false);
    }
}
