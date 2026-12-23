package com.shopmcp.gateway.filter;

import com.shopmcp.gateway.access.AccessPolicy;
import com.shopmcp.gateway.security.InternalHeaders;
import com.shopmcp.gateway.security.ShopClaims;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class ForwardedUserFilter implements GlobalFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;
    private static final String SEPARATOR = ",";

    private final AccessPolicy policy;

    public ForwardedUserFilter(AccessPolicy policy) {
        this.policy = policy;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.getPrincipal()
                .ofType(JwtAuthenticationToken.class)
                .map(token -> withUser(exchange, token.getToken()))
                .defaultIfEmpty(exchange)
                .flatMap(chain::filter);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private ServerWebExchange withUser(ServerWebExchange exchange, Jwt jwt) {
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> forward(headers, jwt))
                .build();
        return exchange.mutate().request(request).build();
    }

    private void forward(HttpHeaders headers, Jwt jwt) {
        headers.set(InternalHeaders.USER_ID, jwt.getSubject());
        setEncoded(headers, InternalHeaders.USER_EMAIL, jwt.getClaimAsString(ShopClaims.EMAIL));
        setEncoded(headers, InternalHeaders.USER_NAME, jwt.getClaimAsString(ShopClaims.NAME));
        headers.set(InternalHeaders.USER_ROLES, joined(roles(jwt)));
        headers.set(InternalHeaders.USER_PERMISSIONS, joined(policy.effectivePermissions(jwt)));
    }

    private static void setEncoded(HttpHeaders headers, String name, String value) {
        if (value != null && !value.isBlank()) {
            headers.set(name, URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
    }

    private static List<String> roles(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ShopClaims.ROLES);
        return roles == null ? List.of() : roles;
    }

    private static String joined(Collection<String> values) {
        return String.join(SEPARATOR, values.stream().sorted().toList());
    }
}
