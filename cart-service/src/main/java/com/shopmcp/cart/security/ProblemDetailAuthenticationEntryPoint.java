package com.shopmcp.cart.security;

import com.shopmcp.cart.exception.ErrorCode;
import com.shopmcp.cart.exception.ProblemDetailFactory;
import com.shopmcp.cart.exception.ProblemDetailWriter;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

public class ProblemDetailAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    private static final String EXPIRED_MARKER = "expired";
    private static final String BEARER_CHALLENGE = "Bearer";

    private final ProblemDetailWriter writer;

    public ProblemDetailAuthenticationEntryPoint(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException exception) {
        boolean expired = exception.getMessage() != null
                && exception.getMessage().toLowerCase(Locale.ROOT).contains(EXPIRED_MARKER);
        ErrorCode code = expired ? ErrorCode.TOKEN_EXPIRED : ErrorCode.UNAUTHORIZED;
        String detail = expired ? "The access token has expired." : "A valid access token is required.";
        return writer.write(exchange, ProblemDetailFactory.create(exchange, code, detail),
                headers -> headers.set(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE));
    }
}
