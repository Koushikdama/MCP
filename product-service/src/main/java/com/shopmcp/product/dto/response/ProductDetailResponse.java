package com.shopmcp.product.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record ProductDetailResponse(String id, String sku, String name, String slug, String description,
                                    String brand, BigDecimal price, BigDecimal mrp, String currency,
                                    Integer discountPercent, CategoryRefResponse category,
                                    List<CategoryRefResponse> breadcrumb, VendorRefResponse vendor,
                                    List<ProductImageResponse> images, List<ProductAttributeResponse> attributes,
                                    AvailabilityResponse availability, BigDecimal ratingAverage,
                                    long ratingCount, Instant createdAt, Instant updatedAt,
                                    String vendorId, String status, Boolean vendorActive) {
}
