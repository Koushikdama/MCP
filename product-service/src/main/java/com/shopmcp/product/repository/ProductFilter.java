package com.shopmcp.product.repository;

import com.shopmcp.product.entity.ProductStatus;
import java.time.Instant;
import java.util.List;

public record ProductFilter(String token, TokenScope tokenScope, List<String> categoryIds, String vendorId,
                            ProductStatus status, Boolean vendorActive, Long minPriceMinor, Long maxPriceMinor,
                            Instant createdFrom, Instant createdTo, String excludedVendorId) {

    public ProductFilter {
        categoryIds = categoryIds == null ? List.of() : List.copyOf(categoryIds);
    }

    public static ProductFilter visible(String token, List<String> categoryIds, String vendorId, Long minPriceMinor,
                                        Long maxPriceMinor) {
        return new ProductFilter(token, TokenScope.CATALOG, categoryIds, vendorId, ProductStatus.ACTIVE, Boolean.TRUE,
                minPriceMinor, maxPriceMinor, null, null, null);
    }

    public static ProductFilter managed(String token, List<String> categoryIds, String vendorId,
                                        ProductStatus status) {
        return managed(token, categoryIds, vendorId, status, null, null);
    }

    public static ProductFilter managed(String token, List<String> categoryIds, String vendorId,
                                        ProductStatus status, Long minPriceMinor, Long maxPriceMinor) {
        return new ProductFilter(token, TokenScope.MANAGEMENT, categoryIds, vendorId, status, null, minPriceMinor,
                maxPriceMinor, null, null, null);
    }

    public ProductFilter createdBetween(Instant from, Instant to) {
        return new ProductFilter(token, tokenScope, categoryIds, vendorId, status, vendorActive, minPriceMinor,
                maxPriceMinor, from, to, excludedVendorId);
    }

    public ProductFilter excludingVendor(String excluded) {
        return new ProductFilter(token, tokenScope, categoryIds, vendorId, status, vendorActive, minPriceMinor,
                maxPriceMinor, createdFrom, createdTo, excluded);
    }

    public boolean hasPriceRange() {
        return minPriceMinor != null || maxPriceMinor != null;
    }

    public enum TokenScope {
        CATALOG,
        MANAGEMENT
    }
}
