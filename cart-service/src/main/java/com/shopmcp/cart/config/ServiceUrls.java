package com.shopmcp.cart.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(String productService, String inventoryService, String vendorService) {
}
