package com.shopmcp.gateway.ratelimit;

import com.shopmcp.gateway.config.GatewayProperties;
import java.util.List;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

@Component
public class AuthRateLimitFilter implements WebFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 30;
    private static final List<PathPattern> CREDENTIAL_PATHS = List.of("/api/auth/**", "/oauth2/authorize",
            "/oauth2/token", "/oauth2/email-action/resend").stream().map(PathPatternParser.defaultInstance::parse)
            .toList();
    private static final PathPattern GOOGLE_CALLBACK = PathPatternParser.defaultInstance
            .parse("/oauth2/google/callback");
    private static final List<PathPattern> LOGIN_PAGE_PATHS = List.of("/oauth2/**",
            "/.well-known/oauth-authorization-server").stream().map(PathPatternParser.defaultInstance::parse).toList();

    private final InMemoryTokenBucketRateLimiter authLimiter;
    private final InMemoryTokenBucketRateLimiter pageLimiter;
    private final ClientKeyResolver keyResolver;
    private final RateLimitRejection rejection;

    public AuthRateLimitFilter(GatewayProperties properties, ClientKeyResolver keyResolver,
                               RateLimitRejection rejection) {
        this.authLimiter = new InMemoryTokenBucketRateLimiter(properties.rateLimits().authPerMinute());
        this.pageLimiter = new InMemoryTokenBucketRateLimiter(properties.rateLimits().userPerMinute());
        this.keyResolver = keyResolver;
        this.rejection = rejection;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return limiterFor(exchange)
                .map(limiter -> keyResolver.ipKey(exchange)
                        .map(limiter::tryAcquire)
                        .flatMap(decision -> decision.allowed() ? chain.filter(exchange)
                                : rejection.reject(exchange, decision)))
                .orElseGet(() -> chain.filter(exchange));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private Optional<InMemoryTokenBucketRateLimiter> limiterFor(ServerWebExchange exchange) {
        PathContainer path = exchange.getRequest().getPath().pathWithinApplication();
        if (HttpMethod.POST.equals(exchange.getRequest().getMethod()) && matches(CREDENTIAL_PATHS, path)
                || GOOGLE_CALLBACK.matches(path)) {
            return Optional.of(authLimiter);
        }
        return matches(LOGIN_PAGE_PATHS, path) ? Optional.of(pageLimiter) : Optional.empty();
    }

    private static boolean matches(List<PathPattern> patterns, PathContainer path) {
        return patterns.stream().anyMatch(pattern -> pattern.matches(path));
    }
}
