package com.shopmcp.order.support;

import com.shopmcp.order.security.UserHeaders;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.reactive.server.WebTestClientConfigurer;

public final class GatewayHeaders {

    private static final String SEPARATOR = ",";
    private static final String USER = "USER";
    private static final String VENDOR = "VENDOR";
    private static final String ADMIN = "ADMIN";
    private static final String SUPPORT_AGENT = "SUPPORT_AGENT";
    private static final String EMAIL_DOMAIN = "@example.com";

    private GatewayHeaders() {
    }

    public static WebTestClientConfigurer customer(String userId) {
        return user(userId, List.of(USER));
    }

    public static WebTestClientConfigurer vendor(String userId) {
        return user(userId, List.of(USER, VENDOR));
    }

    public static WebTestClientConfigurer admin(String userId) {
        return user(userId, List.of(USER, ADMIN));
    }

    public static WebTestClientConfigurer staff(String userId) {
        return user(userId, List.of(USER, SUPPORT_AGENT));
    }

    public static WebTestClientConfigurer user(String userId, List<String> roles) {
        return (builder, httpHandlerBuilder, connector) -> builder
                .defaultHeader(UserHeaders.USER_ID, userId)
                .defaultHeader(UserHeaders.USER_EMAIL, userId + EMAIL_DOMAIN)
                .defaultHeader(UserHeaders.USER_ROLES, String.join(SEPARATOR, roles));
    }

    public static Consumer<HttpHeaders> permissions(String... permissions) {
        return headers -> headers.set(UserHeaders.USER_PERMISSIONS, String.join(SEPARATOR, permissions));
    }
}
