package com.shopmcp.product.dto.request;

import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.UUID;

public record UpdateCategoryRequest(
        @NotBlank @Size(max = ProductConstraints.CATEGORY_NAME_MAX) String name,
        @NotBlank @Size(max = ProductConstraints.CATEGORY_SLUG_MAX) @Pattern(regexp = ProductConstraints.SLUG_PATTERN)
        String slug,
        @Size(max = ProductConstraints.CATEGORY_DESCRIPTION_MAX) String description,
        @UUID String parentId,
        @NotNull @Min(0) @Max(ProductConstraints.DISPLAY_ORDER_MAX) Integer displayOrder,
        @NotNull Boolean active) {
}
