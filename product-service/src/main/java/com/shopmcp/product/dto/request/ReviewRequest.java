package com.shopmcp.product.dto.request;

import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReviewRequest(
        @NotNull @Min(ProductConstraints.RATING_MIN) @Max(ProductConstraints.RATING_MAX) Integer rating,
        @Size(max = ProductConstraints.REVIEW_TITLE_MAX) String title,
        @Size(max = ProductConstraints.REVIEW_COMMENT_MAX) String comment) {
}
