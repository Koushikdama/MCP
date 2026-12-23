package com.shopmcp.inventory.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AdjustStockRequest(
        @NotNull @Min(0) @Max(1000000) Integer availableQuantity,
        @NotBlank @Size(min = 3, max = 255) String reason) {
}
