package com.shopmcp.user.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.firebase-auth")
public record FirebaseAuthProperties(String identityToolkitUrl, String apiKey, Duration timeout) {
}
