package com.shopmcp.product.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;

public record ProductSummaryResponse(String id, String name, String slug, String brand, BigDecimal price,
                                     BigDecimal mrp, String currency, Integer discountPercent,
                                     String primaryImageUrl, CategoryRefResponse category, VendorRefResponse vendor,
                                     @JsonInclude(JsonInclude.Include.ALWAYS) Boolean inStock,
                                     BigDecimal ratingAverage, long ratingCount, String vendorId, String sku,
                                     String status, Boolean vendorActive, Instant createdAt, Instant updatedAt) {
}
