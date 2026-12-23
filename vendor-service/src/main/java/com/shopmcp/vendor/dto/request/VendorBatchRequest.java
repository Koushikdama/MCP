package com.shopmcp.vendor.dto.request;

import com.shopmcp.vendor.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record VendorBatchRequest(
        @NotNull @Size(min = 1, max = ValidationPatterns.BATCH_MAX)
        List<@NotBlank @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE) String>
                vendorIds) {
}
