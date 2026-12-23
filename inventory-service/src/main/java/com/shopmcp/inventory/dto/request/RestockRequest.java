package com.shopmcp.inventory.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RestockRequest(
        @NotNull @Min(1) @Max(100000) Integer quantity,
        @Size(max = 255) String note) {
}
