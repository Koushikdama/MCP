package com.shopmcp.gateway.access;

import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class AccessRuleAuthorizationManager implements ReactiveAuthorizationManager<AuthorizationContext> {

    private static final AuthorizationResult GRANTED = new AuthorizationDecision(true);
    private static final AuthorizationResult DENIED = new AuthorizationDecision(false);

    private final AccessPolicy policy;

    public AccessRuleAuthorizationManager(AccessPolicy policy) {
        this.policy = policy;
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication, AuthorizationContext context) {
        ServerHttpRequest request = context.getExchange().getRequest();
        return policy.match(request.getMethod(), request.getPath().pathWithinApplication())
                .map(rule -> decide(rule, authentication))
                .orElse(Mono.just(DENIED));
    }

    private Mono<AuthorizationResult> decide(CompiledRule rule, Mono<Authentication> authentication) {
        if (rule.access() == AccessLevel.PUBLIC) {
            return Mono.just(GRANTED);
        }
        return authentication
                .filter(Authentication::isAuthenticated)
                .ofType(JwtAuthenticationToken.class)
                .map(token -> rule.access() == AccessLevel.AUTHENTICATED
                        || rule.allows(policy.effectivePermissions(token.getToken())))
                .map(allowed -> allowed ? GRANTED : DENIED)
                .defaultIfEmpty(DENIED);
    }
}
