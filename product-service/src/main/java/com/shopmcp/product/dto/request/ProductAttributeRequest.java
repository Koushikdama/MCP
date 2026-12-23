package com.shopmcp.product.dto.request;

import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProductAttributeRequest(
        @NotBlank @Size(max = ProductConstraints.ATTRIBUTE_NAME_MAX) String name,
        @NotBlank @Size(max = ProductConstraints.ATTRIBUTE_VALUE_MAX) String value) {
}
