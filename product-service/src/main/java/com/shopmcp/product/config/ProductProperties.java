package com.shopmcp.product.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.product")
public record ProductProperties(Duration vendorCacheTtl, int defaultLowStockThreshold, Images images,
                                Wishlist wishlist) {

    public record Images(int maxPerProduct, long maxSizeBytes) {
    }

    public record Wishlist(int maxItems, Duration renotifyAfter, int notifyPageSize, int notifyConcurrency) {
    }
}
