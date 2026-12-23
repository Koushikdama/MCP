package com.shopmcp.notification.security;

import com.shopmcp.notification.exception.ErrorCode;
import com.shopmcp.notification.exception.ProblemDetailFactory;
import com.shopmcp.notification.exception.ProblemDetailWriter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

public class ProblemDetailAccessDeniedHandler implements ServerAccessDeniedHandler {

    private final ProblemDetailWriter writer;

    public ProblemDetailAccessDeniedHandler(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, AccessDeniedException denied) {
        return writer.write(exchange, ProblemDetailFactory.create(exchange, ErrorCode.FORBIDDEN,
                "You are not allowed to perform this action."));
    }
}
