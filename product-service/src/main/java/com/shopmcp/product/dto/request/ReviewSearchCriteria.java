package com.shopmcp.product.dto.request;

import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.hibernate.validator.constraints.UUID;

public record ReviewSearchCriteria(
        @UUID String vendorId,
        @UUID String productId,
        ReviewStatus status,
        @Min(ProductConstraints.RATING_MIN) @Max(ProductConstraints.RATING_MAX) Integer rating,
        Integer page,
        Integer size) {
}
