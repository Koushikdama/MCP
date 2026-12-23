package com.shopmcp.notification.exception;

import jakarta.validation.ConstraintViolationException;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.server.MethodNotAllowedException;
import org.springframework.web.server.MissingRequestValueException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ServerWebInputException;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

public class GlobalExceptionHandler implements WebExceptionHandler, Ordered {

    public static final int ORDER = -2;
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final String GENERIC_ERROR_DETAIL = "An unexpected error occurred.";

    private final ProblemDetailWriter writer;

    public GlobalExceptionHandler(ProblemDetailWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(error);
        }
        ProblemDetail problem = toProblem(exchange, error);
        return writer.write(exchange, problem, headers -> addRetryAfter(error, headers));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private ProblemDetail toProblem(ServerWebExchange exchange, Throwable error) {
        return switch (error) {
            case ShopException shop -> logged(ProblemDetailFactory.create(exchange, shop), shop);
            case WebExchangeBindException bind -> validationProblem(exchange, bindViolations(bind));
            case HandlerMethodValidationException method -> validationProblem(exchange, methodViolations(method));
            case ConstraintViolationException constraint -> validationProblem(exchange, constraintViolations(constraint));
            case MissingRequestValueException missing when IDEMPOTENCY_KEY_HEADER.equalsIgnoreCase(missing.getName()) ->
                    ProblemDetailFactory.create(exchange, ErrorCode.IDEMPOTENCY_KEY_MISSING,
                            "The Idempotency-Key header is required.");
            case ServerWebInputException input -> ProblemDetailFactory.create(exchange, ErrorCode.MALFORMED_REQUEST,
                    "The request could not be read.");
            case MethodNotAllowedException notAllowed -> ProblemDetailFactory.create(exchange,
                    ErrorCode.METHOD_NOT_ALLOWED, "Method " + notAllowed.getHttpMethod() + " is not allowed.");
            case AccessDeniedException denied -> ProblemDetailFactory.create(exchange, ErrorCode.FORBIDDEN,
                    "You are not allowed to perform this action.");
            case AuthenticationException authentication -> ProblemDetailFactory.create(exchange,
                    ErrorCode.UNAUTHORIZED, "Authentication is required.");
            case ResponseStatusException status -> statusProblem(exchange, status.getStatusCode());
            default -> unexpected(exchange, error);
        };
    }

    private ProblemDetail validationProblem(ServerWebExchange exchange, List<FieldViolation> violations) {
        return ProblemDetailFactory.create(exchange, ErrorCode.VALIDATION_FAILED.status(),
                ErrorCode.VALIDATION_FAILED.name(), ErrorCode.VALIDATION_FAILED.title(),
                "One or more fields are invalid.", Map.of(ProblemProperties.ERRORS, violations));
    }

    private List<FieldViolation> bindViolations(WebExchangeBindException bind) {
        Stream<FieldViolation> fields = bind.getFieldErrors().stream()
                .map(this::toViolation);
        Stream<FieldViolation> globals = bind.getGlobalErrors().stream()
                .map(global -> new FieldViolation(global.getObjectName(), global.getDefaultMessage(), null));
        return Stream.concat(fields, globals).toList();
    }

    private FieldViolation toViolation(FieldError fieldError) {
        return new FieldViolation(fieldError.getField(), fieldError.getDefaultMessage(), fieldError.getRejectedValue());
    }

    private List<FieldViolation> methodViolations(HandlerMethodValidationException method) {
        return method.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(resolvable -> resolvable instanceof FieldError fieldError
                                ? toViolation(fieldError)
                                : new FieldViolation(result.getMethodParameter().getParameterName(),
                                        resolvable.getDefaultMessage(), result.getArgument())))
                .toList();
    }

    private List<FieldViolation> constraintViolations(ConstraintViolationException constraint) {
        return constraint.getConstraintViolations().stream()
                .map(violation -> new FieldViolation(violation.getPropertyPath().toString(), violation.getMessage(),
                        violation.getInvalidValue()))
                .toList();
    }

    private ProblemDetail statusProblem(ServerWebExchange exchange, HttpStatusCode statusCode) {
        if (statusCode.value() == HttpStatus.NOT_FOUND.value()) {
            return ProblemDetailFactory.create(exchange, ErrorCode.RESOURCE_NOT_FOUND, "The resource was not found.");
        }
        if (statusCode.value() == HttpStatus.METHOD_NOT_ALLOWED.value()) {
            return ProblemDetailFactory.create(exchange, ErrorCode.METHOD_NOT_ALLOWED, "The method is not allowed.");
        }
        if (statusCode.is4xxClientError()) {
            return ProblemDetailFactory.create(exchange, statusCode, ErrorCode.MALFORMED_REQUEST.name(),
                    ErrorCode.MALFORMED_REQUEST.title(), "The request could not be processed.", Map.of());
        }
        return ProblemDetailFactory.create(exchange, ErrorCode.INTERNAL_ERROR, GENERIC_ERROR_DETAIL);
    }

    private ProblemDetail unexpected(ServerWebExchange exchange, Throwable error) {
        log.atError().setMessage("Unhandled error")
                .addKeyValue("path", exchange.getRequest().getPath().value())
                .setCause(error)
                .log();
        return ProblemDetailFactory.create(exchange, ErrorCode.INTERNAL_ERROR, GENERIC_ERROR_DETAIL);
    }

    private ProblemDetail logged(ProblemDetail problem, ShopException exception) {
        if (exception.getStatus().is5xxServerError()) {
            log.atWarn().setMessage("Request failed")
                    .addKeyValue("code", exception.getCode())
                    .addKeyValue("detail", exception.getMessage())
                    .log();
        }
        return problem;
    }

    private void addRetryAfter(Throwable error, HttpHeaders headers) {
        if (error instanceof RetryableShopException retryable) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryable.retryAfterSeconds()));
        }
    }
}
