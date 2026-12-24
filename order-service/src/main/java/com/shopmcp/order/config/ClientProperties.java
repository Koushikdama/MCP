package com.shopmcp.order.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.clients")
public record ClientProperties(Duration defaultTimeout, Duration paymentTimeout, Duration vendorCacheTtl,
                               long vendorCacheSize) {

    private static final Duration RESPONSE_MARGIN = Duration.ofSeconds(1);

    public Duration defaultResponseTimeout() {
        return defaultTimeout.plus(RESPONSE_MARGIN);
    }
}
