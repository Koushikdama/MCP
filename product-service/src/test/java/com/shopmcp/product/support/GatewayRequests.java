package com.shopmcp.product.support;

import com.shopmcp.product.security.GatewayHeaders;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;

public final class GatewayRequests {

    private static final String SEPARATOR = ",";

    private GatewayRequests() {
    }

    public static Consumer<HttpHeaders> user(String userId, String... roles) {
        return headers -> {
            headers.set(GatewayHeaders.USER_ID, userId);
            headers.set(GatewayHeaders.USER_ROLES, String.join(SEPARATOR, roles));
        };
    }

    public static Consumer<HttpHeaders> profile(String email, String name) {
        return headers -> {
            headers.set(GatewayHeaders.USER_EMAIL, URLEncoder.encode(email, StandardCharsets.UTF_8));
            headers.set(GatewayHeaders.USER_NAME, URLEncoder.encode(name, StandardCharsets.UTF_8));
        };
    }

    public static Consumer<HttpHeaders> permissions(String... permissions) {
        return headers -> headers.set(GatewayHeaders.USER_PERMISSIONS, String.join(SEPARATOR, permissions));
    }
}
