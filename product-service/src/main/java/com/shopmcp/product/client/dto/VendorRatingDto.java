package com.shopmcp.product.client.dto;

import java.math.BigDecimal;

public record VendorRatingDto(BigDecimal average, long count) {
}
