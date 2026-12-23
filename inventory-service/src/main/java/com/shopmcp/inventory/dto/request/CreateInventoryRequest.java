package com.shopmcp.inventory.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.UUID;

public record CreateInventoryRequest(
        @NotBlank @UUID String productId,
        @NotBlank @UUID String vendorId,
        @NotNull @Min(0) @Max(100000) Integer initialQuantity,
        @Min(0) @Max(10000) Integer lowStockThreshold) {
}
