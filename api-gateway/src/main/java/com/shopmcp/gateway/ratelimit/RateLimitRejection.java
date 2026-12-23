package com.shopmcp.gateway.ratelimit;

import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ProblemDetailFactory;
import com.shopmcp.gateway.exception.ProblemDetailWriter;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class RateLimitRejection {

    private final ProblemDetailWriter writer;

    public RateLimitRejection(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    public Mono<Void> reject(ServerWebExchange exchange, RateLimitDecision decision) {
        return writer.write(exchange,
                ProblemDetailFactory.create(exchange, ErrorCode.RATE_LIMITED, "Too many requests. Please slow down."),
                headers -> headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds())));
    }
}
