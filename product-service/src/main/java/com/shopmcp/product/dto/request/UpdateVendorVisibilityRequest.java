package com.shopmcp.product.dto.request;

import jakarta.validation.constraints.NotNull;

public record UpdateVendorVisibilityRequest(@NotNull Boolean vendorActive) {
}
