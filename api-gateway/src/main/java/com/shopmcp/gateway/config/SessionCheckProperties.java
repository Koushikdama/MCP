package com.shopmcp.gateway.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway.session-check")
public record SessionCheckProperties(Duration cacheTtl) {

    public SessionCheckProperties {
        if (cacheTtl == null || cacheTtl.isNegative()) {
            throw new IllegalStateException("shopmcp.gateway.session-check.cache-ttl must not be negative");
        }
    }
}
