package com.shopmcp.notification.security;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;

public final class GatewayTestHeaders {

    private GatewayTestHeaders() {
    }

    public static Consumer<HttpHeaders> user(String userId, String... roles) {
        return headers -> {
            headers.set(GatewayHeaders.USER_ID, userId);
            headers.set(GatewayHeaders.USER_ROLES, String.join(",", roles));
        };
    }

    public static Consumer<HttpHeaders> user(String userId, String email, String name, String roles,
                                             String permissions) {
        return headers -> {
            headers.set(GatewayHeaders.USER_ID, userId);
            headers.set(GatewayHeaders.USER_EMAIL, URLEncoder.encode(email, StandardCharsets.UTF_8));
            headers.set(GatewayHeaders.USER_NAME, URLEncoder.encode(name, StandardCharsets.UTF_8));
            headers.set(GatewayHeaders.USER_ROLES, roles);
            headers.set(GatewayHeaders.USER_PERMISSIONS, permissions);
        };
    }

    public static Consumer<HttpHeaders> permissions(String permissions) {
        return headers -> headers.set(GatewayHeaders.USER_PERMISSIONS, permissions);
    }
}
