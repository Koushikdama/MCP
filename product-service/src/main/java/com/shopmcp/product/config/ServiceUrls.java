package com.shopmcp.product.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(String vendorService, String inventoryService, String orderService,
                          String notificationService) {
}
