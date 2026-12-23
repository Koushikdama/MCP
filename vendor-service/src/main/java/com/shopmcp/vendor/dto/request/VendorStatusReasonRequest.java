package com.shopmcp.vendor.dto.request;

import com.shopmcp.vendor.validation.TextNormalizer;
import com.shopmcp.vendor.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VendorStatusReasonRequest(
        @NotBlank @Size(min = ValidationPatterns.REASON_MIN, max = ValidationPatterns.REASON_MAX) String reason) {

    public VendorStatusReasonRequest {
        reason = TextNormalizer.trim(reason);
    }
}
