package com.shopmcp.gateway.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway.google")
public record GoogleProperties(String clientId, String clientSecret, String redirectUri, String authorizationUri,
                               String tokenUri, String jwkSetUri, List<String> issuers, Duration timeout) {

    public GoogleProperties {
        issuers = issuers == null ? List.of() : List.copyOf(issuers);
    }

    public boolean enabled() {
        return hasText(clientId) && hasText(clientSecret);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "GoogleProperties[clientId=" + clientId + ", redirectUri=" + redirectUri + "]";
    }
}
