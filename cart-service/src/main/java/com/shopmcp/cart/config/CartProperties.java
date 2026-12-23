package com.shopmcp.cart.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.cart")
public record CartProperties(int maxLines, int maxQuantityPerLine, Duration downstreamTimeout) {

    public static final int DEFAULT_MAX_LINES = 50;
    public static final int DEFAULT_MAX_QUANTITY_PER_LINE = 10;
    public static final Duration DEFAULT_DOWNSTREAM_TIMEOUT = Duration.ofSeconds(2);

    public CartProperties {
        maxLines = maxLines > 0 ? maxLines : DEFAULT_MAX_LINES;
        maxQuantityPerLine = maxQuantityPerLine > 0 ? maxQuantityPerLine : DEFAULT_MAX_QUANTITY_PER_LINE;
        downstreamTimeout = downstreamTimeout == null ? DEFAULT_DOWNSTREAM_TIMEOUT : downstreamTimeout;
    }
}
