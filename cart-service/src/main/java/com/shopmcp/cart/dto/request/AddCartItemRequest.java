package com.shopmcp.cart.dto.request;

import com.shopmcp.cart.validation.QuantityLimits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.UUID;

public record AddCartItemRequest(
        @NotBlank @UUID String productId,
        @NotNull @Min(QuantityLimits.MIN_QUANTITY) @Max(QuantityLimits.MAX_QUANTITY) Integer quantity) {
}
