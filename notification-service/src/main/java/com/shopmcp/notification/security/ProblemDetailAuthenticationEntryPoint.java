package com.shopmcp.notification.security;

import com.shopmcp.notification.exception.ErrorCode;
import com.shopmcp.notification.exception.ProblemDetailFactory;
import com.shopmcp.notification.exception.ProblemDetailWriter;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

public class ProblemDetailAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    private static final String BEARER_CHALLENGE = "Bearer";

    private final ProblemDetailWriter writer;

    public ProblemDetailAuthenticationEntryPoint(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException exception) {
        return writer.write(exchange,
                ProblemDetailFactory.create(exchange, ErrorCode.UNAUTHORIZED, "A valid access token is required."),
                headers -> headers.set(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE));
    }
}
