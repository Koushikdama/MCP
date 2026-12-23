package com.shopmcp.gateway.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.security")
public record ShopSecurityProperties(String authProjectId, String jwkSetUri, String issuerPrefix) {

    public static final String DEFAULT_JWK_SET_URI =
            "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
    public static final String DEFAULT_ISSUER_PREFIX = "https://securetoken.google.com/";

    public ShopSecurityProperties {
        jwkSetUri = jwkSetUri == null || jwkSetUri.isBlank() ? DEFAULT_JWK_SET_URI : jwkSetUri;
        issuerPrefix = issuerPrefix == null || issuerPrefix.isBlank() ? DEFAULT_ISSUER_PREFIX : issuerPrefix;
    }

    public String issuer() {
        return issuerPrefix + authProjectId;
    }

    public String audience() {
        return authProjectId;
    }
}
