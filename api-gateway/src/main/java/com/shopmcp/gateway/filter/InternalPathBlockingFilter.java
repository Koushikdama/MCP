package com.shopmcp.gateway.filter;

import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ProblemDetailFactory;
import com.shopmcp.gateway.exception.ProblemDetailWriter;
import com.shopmcp.gateway.security.InternalHeaders;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
public class InternalPathBlockingFilter implements WebFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;
    private static final String INTERNAL_ROOT = "/internal";

    private final ProblemDetailWriter writer;

    public InternalPathBlockingFilter(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (path.equals(INTERNAL_ROOT) || path.startsWith(InternalHeaders.INTERNAL_PATH_PREFIX)) {
            return writer.write(exchange, ProblemDetailFactory.create(exchange, ErrorCode.RESOURCE_NOT_FOUND,
                    "The resource was not found."));
        }
        return chain.filter(exchange);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
