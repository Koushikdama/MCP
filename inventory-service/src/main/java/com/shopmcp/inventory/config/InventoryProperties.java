package com.shopmcp.inventory.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.inventory")
public record InventoryProperties(int maxStockPerProduct, int defaultLowStockThreshold, Reservation reservation,
                                  Expiry expiry, VendorCache vendorCache) {

    public record Reservation(int defaultTtlMinutes) {
    }

    public record Expiry(Duration gracePeriod, int batchSize) {
    }

    public record VendorCache(Duration ttl, long maxSize) {
    }
}
