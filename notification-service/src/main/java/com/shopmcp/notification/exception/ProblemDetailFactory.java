package com.shopmcp.notification.exception;

import com.shopmcp.notification.web.CorrelationId;
import java.net.URI;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.server.ServerWebExchange;

public final class ProblemDetailFactory {

    private ProblemDetailFactory() {
    }

    public static ProblemDetail create(ServerWebExchange exchange, HttpStatusCode status, String code,
                                       String title, String detail, Map<String, Object> properties) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(ProblemProperties.TYPE_BASE_URI + toKebabCase(code)));
        problem.setTitle(title);
        problem.setInstance(URI.create(exchange.getRequest().getPath().value()));
        problem.setProperty(ProblemProperties.CODE, code);
        CorrelationId.from(exchange).ifPresent(id -> problem.setProperty(ProblemProperties.CORRELATION_ID, id));
        problem.setProperty(ProblemProperties.TIMESTAMP, Instant.now().toString());
        properties.forEach(problem::setProperty);
        return problem;
    }

    public static ProblemDetail create(ServerWebExchange exchange, ErrorCode errorCode, String detail) {
        return create(exchange, errorCode.status(), errorCode.name(), errorCode.title(), detail, Map.of());
    }

    public static ProblemDetail create(ServerWebExchange exchange, ShopException exception) {
        return create(exchange, exception.getStatus(), exception.getCode(), exception.getTitle(),
                exception.getMessage(), exception.getProperties());
    }

    static String toKebabCase(String code) {
        return code.toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
