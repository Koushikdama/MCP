package com.shopmcp.order.security;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class GatewayUserFilter implements WebFilter {

    private static final String SEPARATOR = ",";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return resolve(exchange.getRequest().getHeaders())
                .map(user -> chain.filter(exchange)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(user))))
                .orElseGet(() -> chain.filter(exchange));
    }

    public static Optional<CurrentUser> resolve(HttpHeaders headers) {
        String userId = headers.getFirst(UserHeaders.USER_ID);
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new CurrentUser(userId.trim(),
                decoded(headers.getFirst(UserHeaders.USER_EMAIL)).orElse(null),
                decoded(headers.getFirst(UserHeaders.USER_NAME)).orElse(null),
                list(headers.getFirst(UserHeaders.USER_ROLES)),
                list(headers.getFirst(UserHeaders.USER_PERMISSIONS))));
    }

    static Set<String> list(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(SEPARATOR))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Optional<String> decoded(String header) {
        return Optional.ofNullable(header)
                .filter(value -> !value.isBlank())
                .map(value -> URLDecoder.decode(value, StandardCharsets.UTF_8));
    }
}
