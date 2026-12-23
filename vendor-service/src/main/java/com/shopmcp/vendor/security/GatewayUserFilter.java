package com.shopmcp.vendor.security;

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
        HttpHeaders headers = exchange.getRequest().getHeaders();
        Set<String> permissions = commaSeparated(headers.getFirst(InternalHeaders.USER_PERMISSIONS));
        Mono<Void> filtered = currentUser(headers, permissions)
                .map(user -> chain.filter(exchange)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(user))))
                .orElseGet(() -> chain.filter(exchange));
        return filtered.contextWrite(context -> GatewayPermissions.withPermissions(context, permissions));
    }

    static Optional<CurrentUser> currentUser(HttpHeaders headers, Set<String> permissions) {
        return present(headers.getFirst(InternalHeaders.USER_ID))
                .map(userId -> new CurrentUser(userId,
                        decoded(headers.getFirst(InternalHeaders.USER_EMAIL)).orElse(null),
                        decoded(headers.getFirst(InternalHeaders.USER_NAME)).orElse(null),
                        commaSeparated(headers.getFirst(InternalHeaders.USER_ROLES)),
                        permissions));
    }

    static Set<String> commaSeparated(String header) {
        return present(header)
                .map(value -> Arrays.stream(value.split(SEPARATOR))
                        .map(String::trim)
                        .filter(item -> !item.isEmpty())
                        .collect(Collectors.toUnmodifiableSet()))
                .orElseGet(Set::of);
    }

    private static Optional<String> decoded(String header) {
        return present(header).map(GatewayUserFilter::urlDecode);
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return value;
        }
    }

    private static Optional<String> present(String header) {
        return Optional.ofNullable(header).map(String::trim).filter(value -> !value.isEmpty());
    }
}
