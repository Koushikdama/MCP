package com.shopmcp.order.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.clients")
public record ClientProperties(Duration defaultTimeout, Duration paymentTimeout, Duration vendorCacheTtl,
                               long vendorCacheSize) {
}
