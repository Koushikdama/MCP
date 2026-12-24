package com.shopmcp.vendor.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record UpdateRatingRequest(
        @NotNull @DecimalMin("0.0") @DecimalMax("5.0") BigDecimal average,
        @NotNull @Min(0) Integer count) {
}
