package com.shopmcp.vendor.repository;

import com.shopmcp.vendor.entity.VendorStatus;
import java.util.Optional;

public record VendorSearch(Optional<VendorStatus> status, Optional<String> searchToken, VendorSortField sortField,
                           boolean descending) {

    public static VendorSearch approvedByStoreName(Optional<String> searchToken) {
        return new VendorSearch(Optional.of(VendorStatus.APPROVED), searchToken, VendorSortField.STORE_NAME, false);
    }
}
