package com.shopmcp.inventory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(String vendorService, String notificationService, String productService) {
}
