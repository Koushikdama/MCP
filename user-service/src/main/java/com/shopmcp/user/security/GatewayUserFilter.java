package com.shopmcp.user.security;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class GatewayUserFilter implements WebFilter {

    private static final String SEPARATOR = ",";
    private static final String NO_CREDENTIALS = "";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return currentUser(exchange.getRequest().getHeaders())
                .map(user -> chain.filter(exchange)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication(user))))
                .orElseGet(() -> chain.filter(exchange));
    }

    public static Optional<CurrentUser> currentUser(HttpHeaders headers) {
        return Optional.ofNullable(headers.getFirst(GatewayHeaders.USER_ID))
                .map(String::trim)
                .filter(userId -> !userId.isEmpty())
                .map(userId -> new CurrentUser(userId,
                        decoded(headers.getFirst(GatewayHeaders.USER_EMAIL)).orElse(null),
                        decoded(headers.getFirst(GatewayHeaders.USER_NAME)).orElse(null),
                        split(headers.getFirst(GatewayHeaders.USER_ROLES)),
                        split(headers.getFirst(GatewayHeaders.USER_PERMISSIONS))));
    }

    public static Authentication authentication(CurrentUser user) {
        return new PreAuthenticatedAuthenticationToken(user, NO_CREDENTIALS, authorities(user));
    }

    static Set<GrantedAuthority> authorities(CurrentUser user) {
        return user.roles().stream()
                .map(role -> new SimpleGrantedAuthority(SystemRole.AUTHORITY_PREFIX + role))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Optional<String> decoded(String value) {
        return Optional.ofNullable(value)
                .filter(raw -> !raw.isBlank())
                .map(GatewayUserFilter::urlDecode);
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return value;
        }
    }

    private static Set<String> split(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(SEPARATOR))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
