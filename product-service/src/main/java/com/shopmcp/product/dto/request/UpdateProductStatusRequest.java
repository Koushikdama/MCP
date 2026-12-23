package com.shopmcp.product.dto.request;

import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateProductStatusRequest(
        @NotNull ProductStatus status,
        @Size(max = ProductConstraints.REASON_MAX) String reason) {
}
