package com.shopmcp.product.dto.request;

import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateReviewStatusRequest(
        @NotNull ReviewStatus status,
        @Size(max = ProductConstraints.REASON_MAX) String reason) {
}
