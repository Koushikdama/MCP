package com.shopmcp.product.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.downstream")
public record DownstreamProperties(Duration inventoryCreateTimeout, Duration defaultTimeout) {

    private static final Duration RESPONSE_MARGIN = Duration.ofSeconds(1);

    public Duration inventoryResponseTimeout() {
        return inventoryCreateTimeout.plus(RESPONSE_MARGIN);
    }

    public Duration defaultResponseTimeout() {
        return defaultTimeout.plus(RESPONSE_MARGIN);
    }
}
