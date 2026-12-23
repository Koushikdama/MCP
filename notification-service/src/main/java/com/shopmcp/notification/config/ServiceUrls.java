package com.shopmcp.notification.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("shopmcp.services")
public record ServiceUrls(@NotBlank String userService, @NotBlank String vendorService) {
}
