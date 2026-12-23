package com.shopmcp.gateway.security;

import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ProblemDetailFactory;
import com.shopmcp.gateway.exception.ProblemDetailWriter;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

public class ProblemDetailAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    private static final String EXPIRED_MARKER = "expired";
    private static final String REVOKED_MARKER = "revoked";
    private static final String BEARER_CHALLENGE = "Bearer";

    private final ProblemDetailWriter writer;

    public ProblemDetailAuthenticationEntryPoint(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException exception) {
        String message = exception.getMessage() == null ? "" : exception.getMessage().toLowerCase(Locale.ROOT);
        if (message.contains(REVOKED_MARKER)) {
            return write(exchange, ErrorCode.TOKEN_REVOKED, "The access token was revoked. Sign in again.");
        }
        if (message.contains(EXPIRED_MARKER)) {
            return write(exchange, ErrorCode.TOKEN_EXPIRED, "The access token has expired.");
        }
        return write(exchange, ErrorCode.UNAUTHORIZED, "A valid access token is required.");
    }

    private Mono<Void> write(ServerWebExchange exchange, ErrorCode code, String detail) {
        return writer.write(exchange, ProblemDetailFactory.create(exchange, code, detail),
                headers -> headers.set(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE));
    }
}
