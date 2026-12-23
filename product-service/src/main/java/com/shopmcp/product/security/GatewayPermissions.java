package com.shopmcp.product.security;

import java.util.Set;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

public final class GatewayPermissions {

    private static final String CONTEXT_KEY = GatewayPermissions.class.getName();

    private GatewayPermissions() {
    }

    public static Context withPermissions(Context context, Set<String> permissions) {
        return context.put(CONTEXT_KEY, Set.copyOf(permissions));
    }

    public static Mono<Set<String>> current() {
        return Mono.deferContextual(context -> Mono.just(context.<Set<String>>getOrDefault(CONTEXT_KEY, Set.of())));
    }
}
