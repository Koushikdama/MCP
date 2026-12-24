package com.shopmcp.product.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

public record WishlistItemResponse(String productId, String productName, boolean available,
                                   @JsonInclude(JsonInclude.Include.ALWAYS) Boolean inStock, Instant addedAt,
                                   ProductSummaryResponse product) {
}
