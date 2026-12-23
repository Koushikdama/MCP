package com.shopmcp.notification.web;

import java.util.Optional;
import org.springframework.web.server.ServerWebExchange;
import reactor.util.context.ContextView;

public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String CONTEXT_KEY = "correlationId";
    public static final String MDC_KEY = "correlationId";
    public static final String EXCHANGE_ATTRIBUTE = CorrelationId.class.getName();

    private CorrelationId() {
    }

    public static Optional<String> from(ServerWebExchange exchange) {
        return Optional.ofNullable(exchange.getAttribute(EXCHANGE_ATTRIBUTE));
    }

    public static Optional<String> from(ContextView context) {
        return context.getOrEmpty(CONTEXT_KEY);
    }
}
