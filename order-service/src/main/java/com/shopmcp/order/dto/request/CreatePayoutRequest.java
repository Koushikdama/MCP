package com.shopmcp.order.dto.request;

import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreatePayoutRequest(
        @NotBlank @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String vendorId,
        @NotBlank @Size(max = 100) String reference,
        @Size(max = 500) String note) {
}
