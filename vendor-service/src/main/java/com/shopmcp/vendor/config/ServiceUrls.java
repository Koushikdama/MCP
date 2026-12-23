package com.shopmcp.vendor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(String userService, String productService, String notificationService) {
}
