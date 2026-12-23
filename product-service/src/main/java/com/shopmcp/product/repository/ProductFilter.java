package com.shopmcp.product.repository;

import com.shopmcp.product.entity.ProductStatus;
import java.util.List;

public record ProductFilter(String token, TokenScope tokenScope, List<String> categoryIds, String vendorId,
                            ProductStatus status, Boolean vendorActive, Long minPriceMinor, Long maxPriceMinor) {

    public ProductFilter {
        categoryIds = categoryIds == null ? List.of() : List.copyOf(categoryIds);
    }

    public static ProductFilter visible(String token, List<String> categoryIds, String vendorId, Long minPriceMinor,
                                        Long maxPriceMinor) {
        return new ProductFilter(token, TokenScope.CATALOG, categoryIds, vendorId, ProductStatus.ACTIVE, Boolean.TRUE,
                minPriceMinor, maxPriceMinor);
    }

    public static ProductFilter managed(String token, List<String> categoryIds, String vendorId,
                                        ProductStatus status) {
        return managed(token, categoryIds, vendorId, status, null, null);
    }

    public static ProductFilter managed(String token, List<String> categoryIds, String vendorId,
                                        ProductStatus status, Long minPriceMinor, Long maxPriceMinor) {
        return new ProductFilter(token, TokenScope.MANAGEMENT, categoryIds, vendorId, status, null, minPriceMinor,
                maxPriceMinor);
    }

    public boolean hasPriceRange() {
        return minPriceMinor != null || maxPriceMinor != null;
    }

    public enum TokenScope {
        CATALOG,
        MANAGEMENT
    }
}
