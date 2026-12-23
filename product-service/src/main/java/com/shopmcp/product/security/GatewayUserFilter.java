package com.shopmcp.product.security;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class GatewayUserFilter implements WebFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 20;
    private static final String SEPARATOR = ",";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        Set<String> permissions = list(headers.getFirst(GatewayHeaders.USER_PERMISSIONS));
        Mono<Void> filtered = currentUser(headers, permissions)
                .map(user -> chain.filter(exchange)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(user))))
                .orElseGet(() -> chain.filter(exchange));
        return filtered.contextWrite(context -> GatewayPermissions.withPermissions(context, permissions));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    static Optional<CurrentUser> currentUser(HttpHeaders headers, Set<String> permissions) {
        return text(headers.getFirst(GatewayHeaders.USER_ID))
                .map(userId -> new CurrentUser(userId,
                        decoded(headers.getFirst(GatewayHeaders.USER_EMAIL)).orElse(null),
                        decoded(headers.getFirst(GatewayHeaders.USER_NAME)).orElse(null),
                        list(headers.getFirst(GatewayHeaders.USER_ROLES)),
                        permissions));
    }

    private static Optional<String> text(String value) {
        return Optional.ofNullable(value).map(String::trim).filter(trimmed -> !trimmed.isEmpty());
    }

    private static Optional<String> decoded(String value) {
        return text(value).map(GatewayUserFilter::urlDecoded);
    }

    private static String urlDecoded(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return raw;
        }
    }

    private static Set<String> list(String value) {
        return text(value)
                .map(raw -> Arrays.stream(raw.split(SEPARATOR))
                        .map(String::trim)
                        .filter(item -> !item.isEmpty())
                        .collect(Collectors.toUnmodifiableSet()))
                .orElse(Set.of());
    }
}
