package com.shopmcp.notification.web;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class CorrelationIdFilter implements WebFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE;
    private static final Pattern ACCEPTED_FORMAT = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String correlationId = resolve(exchange.getRequest());
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> headers.set(CorrelationId.HEADER, correlationId))
                .build();
        ServerWebExchange mutated = exchange.mutate().request(request).build();
        mutated.getAttributes().put(CorrelationId.EXCHANGE_ATTRIBUTE, correlationId);
        mutated.getResponse().getHeaders().set(CorrelationId.HEADER, correlationId);
        return chain.filter(mutated)
                .contextWrite(context -> context.put(CorrelationId.CONTEXT_KEY, correlationId));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private String resolve(ServerHttpRequest request) {
        String incoming = request.getHeaders().getFirst(CorrelationId.HEADER);
        if (incoming != null && ACCEPTED_FORMAT.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString();
    }
}
