package com.shopmcp.cart.security;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.reactive.server.WebTestClient;

public final class GatewayUserHeaders {

    private static final String SEPARATOR = ",";

    private GatewayUserHeaders() {
    }

    public static Consumer<HttpHeaders> user(String userId) {
        return user(userId, List.of(SystemRole.USER.name()), List.of());
    }

    public static Consumer<HttpHeaders> user(String userId, List<String> roles, List<String> permissions) {
        return headers -> {
            headers.set(GatewayHeaders.USER_ID, userId);
            headers.set(GatewayHeaders.USER_ROLES, String.join(SEPARATOR, roles));
            headers.set(GatewayHeaders.USER_PERMISSIONS, String.join(SEPARATOR, permissions));
        };
    }

    public static Consumer<HttpHeaders> profile(String email, String name) {
        return headers -> {
            headers.set(GatewayHeaders.USER_EMAIL, URLEncoder.encode(email, StandardCharsets.UTF_8));
            headers.set(GatewayHeaders.USER_NAME, URLEncoder.encode(name, StandardCharsets.UTF_8));
        };
    }

    public static WebTestClient as(WebTestClient client, Consumer<HttpHeaders> headers) {
        return client.mutate().defaultHeaders(headers).build();
    }

    public static WebTestClient asUser(WebTestClient client, String userId) {
        return as(client, user(userId));
    }
}
