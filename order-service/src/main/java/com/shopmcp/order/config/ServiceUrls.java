package com.shopmcp.order.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(String cartService, String userService, String productService, String inventoryService,
                          String paymentService, String notificationService, String vendorService) {
}
