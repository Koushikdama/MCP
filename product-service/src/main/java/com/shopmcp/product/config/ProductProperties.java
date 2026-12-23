package com.shopmcp.product.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.product")
public record ProductProperties(Duration vendorCacheTtl, int defaultLowStockThreshold, Images images) {

    public record Images(int maxPerProduct, long maxSizeBytes) {
    }
}
