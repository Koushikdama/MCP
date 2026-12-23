package com.shopmcp.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway")
public record GatewayProperties(ServiceUrls services, List<String> corsAllowedOrigins, RateLimits rateLimits) {

    public GatewayProperties {
        corsAllowedOrigins = corsAllowedOrigins == null ? List.of() : List.copyOf(corsAllowedOrigins);
    }

    public record ServiceUrls(String userService, String vendorService, String productService,
                              String inventoryService, String cartService, String orderService,
                              String paymentService, String notificationService) {
    }

    public record RateLimits(int authPerMinute, int userPerMinute) {
    }
}
