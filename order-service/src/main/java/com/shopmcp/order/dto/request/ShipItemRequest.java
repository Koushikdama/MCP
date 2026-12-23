package com.shopmcp.order.dto.request;

import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ShipItemRequest(
        @NotBlank @Size(max = 50) String carrier,
        @NotBlank @Size(min = 5, max = 50) @Pattern(regexp = RequestPatterns.TRACKING_NUMBER) String trackingNumber) {
}
