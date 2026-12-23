package com.shopmcp.inventory.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record UpdateThresholdRequest(
        @NotNull @Min(0) @Max(10000) Integer lowStockThreshold) {
}
