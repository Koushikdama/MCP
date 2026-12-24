package com.shopmcp.vendor.dto.request;

import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.validation.ValidationPatterns;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record InternalVendorSearchRequest(
        @Size(max = ValidationPatterns.SEARCH_MAX) String search,
        VendorStatus status,
        Instant createdFrom,
        Instant createdTo,
        Integer page,
        Integer size,
        String sort) {

    public boolean hasDateRange() {
        return createdFrom != null || createdTo != null;
    }
}
