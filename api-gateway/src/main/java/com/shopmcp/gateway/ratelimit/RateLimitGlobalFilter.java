package com.shopmcp.gateway.ratelimit;

import com.shopmcp.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    private final InMemoryTokenBucketRateLimiter userLimiter;
    private final ClientKeyResolver keyResolver;
    private final RateLimitRejection rejection;

    public RateLimitGlobalFilter(GatewayProperties properties, ClientKeyResolver keyResolver,
                                 RateLimitRejection rejection) {
        this.userLimiter = new InMemoryTokenBucketRateLimiter(properties.rateLimits().userPerMinute());
        this.keyResolver = keyResolver;
        this.rejection = rejection;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return keyResolver.userKey(exchange)
                .map(userLimiter::tryAcquire)
                .flatMap(decision -> decision.allowed() ? chain.filter(exchange)
                        : rejection.reject(exchange, decision));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
