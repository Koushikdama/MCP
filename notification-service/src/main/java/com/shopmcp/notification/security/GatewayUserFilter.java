package com.shopmcp.notification.security;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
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

    private static final String NO_CREDENTIALS = "";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        Set<String> permissions = GatewayPermissions.parse(headers.getFirst(GatewayHeaders.USER_PERMISSIONS));
        Optional<Authentication> authentication = currentUser(headers, permissions).map(GatewayUserFilter::authenticate);
        Mono<Void> filtered = authentication
                .map(auth -> chain.filter(exchange).contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth)))
                .orElseGet(() -> chain.filter(exchange));
        return filtered.contextWrite(context -> GatewayPermissions.withPermissions(context, permissions));
    }

    static Optional<CurrentUser> currentUser(HttpHeaders headers, Set<String> permissions) {
        return Optional.ofNullable(headers.getFirst(GatewayHeaders.USER_ID))
                .map(String::trim)
                .filter(userId -> !userId.isEmpty())
                .map(userId -> new CurrentUser(userId,
                        decoded(headers.getFirst(GatewayHeaders.USER_EMAIL)).orElse(null),
                        decoded(headers.getFirst(GatewayHeaders.USER_NAME)).orElse(null),
                        GatewayPermissions.parse(headers.getFirst(GatewayHeaders.USER_ROLES)),
                        permissions));
    }

    static Authentication authenticate(CurrentUser user) {
        Set<GrantedAuthority> authorities = user.roles().stream()
                .map(role -> new SimpleGrantedAuthority(SystemRole.AUTHORITY_PREFIX + role))
                .collect(Collectors.toUnmodifiableSet());
        return new PreAuthenticatedAuthenticationToken(user, NO_CREDENTIALS, authorities);
    }

    private static Optional<String> decoded(String value) {
        return Optional.ofNullable(value)
                .filter(raw -> !raw.isBlank())
                .map(raw -> URLDecoder.decode(raw, StandardCharsets.UTF_8));
    }
}
