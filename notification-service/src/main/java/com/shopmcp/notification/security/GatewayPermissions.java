package com.shopmcp.notification.security;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

public final class GatewayPermissions {

    private static final String CONTEXT_KEY = GatewayPermissions.class.getName();
    private static final String SEPARATOR = ",";

    private GatewayPermissions() {
    }

    public static Set<String> parse(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(SEPARATOR))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public static Context withPermissions(Context context, Set<String> permissions) {
        return context.put(CONTEXT_KEY, Set.copyOf(permissions));
    }

    public static Mono<Set<String>> current() {
        return Mono.deferContextual(context -> Mono.just(context.<Set<String>>getOrDefault(CONTEXT_KEY, Set.of())));
    }
}
