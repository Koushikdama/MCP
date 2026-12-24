package com.shopmcp.product.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record ManagedProductResponse(String id, String vendorId, String sku, String name, String slug,
                                     String description, String brand, BigDecimal price, BigDecimal mrp,
                                     String currency, String status, boolean vendorActive,
                                     boolean deactivatedByAdmin, CategoryRefResponse category,
                                     List<ProductImageResponse> images,
                                     List<ProductAttributeResponse> attributes, InventoryInfoResponse inventory,
                                     BigDecimal ratingAverage, long ratingCount, long version,
                                     Instant createdAt, Instant updatedAt) {
}
