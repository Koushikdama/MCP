package com.shopmcp.notification.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("shopmcp.email")
public record EmailProperties(@NotBlank String sender, @NotBlank String from, @Positive int previewLength) {
}
