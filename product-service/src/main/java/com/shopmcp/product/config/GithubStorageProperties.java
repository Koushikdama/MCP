package com.shopmcp.product.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.github")
public record GithubStorageProperties(String apiBaseUrl, String rawBaseUrl, String token, String owner, String repo,
                                      String branch, String pathPrefix, Duration timeout,
                                      Duration conflictRetryBackoff) {

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }
}
