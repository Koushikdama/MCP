package com.shopmcp.vendor.security;

import com.shopmcp.vendor.exception.ErrorCode;
import com.shopmcp.vendor.exception.ProblemDetailFactory;
import com.shopmcp.vendor.exception.ProblemDetailWriter;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

public class ProblemDetailAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    private final ProblemDetailWriter writer;

    public ProblemDetailAuthenticationEntryPoint(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException exception) {
        return writer.write(exchange, ProblemDetailFactory.create(exchange, ErrorCode.UNAUTHORIZED,
                "Authentication is required."));
    }
}
