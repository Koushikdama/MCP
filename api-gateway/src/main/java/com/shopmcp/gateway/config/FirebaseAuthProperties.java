package com.shopmcp.gateway.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway.firebase-auth")
public record FirebaseAuthProperties(String apiKey, String identityToolkitUrl, String secureTokenUrl,
                                     Duration timeout) {
}
