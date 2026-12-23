package com.shopmcp.notification.client;

import com.shopmcp.notification.exception.DownstreamTimeoutException;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import com.shopmcp.notification.exception.ShopException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class DownstreamGuard {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(2);
    private static final float FAILURE_RATE_THRESHOLD = 50f;
    private static final int SLIDING_WINDOW_SIZE = 20;
    private static final Duration OPEN_STATE_DURATION = Duration.ofSeconds(30);

    private final CircuitBreakerRegistry registry;

    public DownstreamGuard() {
        this(CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .failureRateThreshold(FAILURE_RATE_THRESHOLD)
                .slidingWindowSize(SLIDING_WINDOW_SIZE)
                .minimumNumberOfCalls(SLIDING_WINDOW_SIZE)
                .waitDurationInOpenState(OPEN_STATE_DURATION)
                .recordException(RetryPolicy::isTransient)
                .build()));
    }

    public DownstreamGuard(CircuitBreakerRegistry registry) {
        this.registry = registry;
    }

    public <T> Mono<T> read(String service, Mono<T> call) {
        return read(service, call, DEFAULT_TIMEOUT);
    }

    public <T> Mono<T> read(String service, Mono<T> call, Duration timeout) {
        return call.timeout(timeout)
                .retryWhen(RetryPolicy.transientRetry())
                .transformDeferred(CircuitBreakerOperator.of(breaker(service)))
                .onErrorMap(error -> translate(service, error));
    }

    public <T> Flux<T> readMany(String service, Flux<T> call) {
        return readMany(service, call, DEFAULT_TIMEOUT);
    }

    public <T> Flux<T> readMany(String service, Flux<T> call, Duration timeout) {
        return call.timeout(timeout)
                .retryWhen(RetryPolicy.transientRetry())
                .transformDeferred(CircuitBreakerOperator.of(breaker(service)))
                .onErrorMap(error -> translate(service, error));
    }

    public <T> Mono<T> idempotentWrite(String service, Mono<T> call, Duration timeout) {
        return read(service, call, timeout);
    }

    public <T> Mono<T> write(String service, Mono<T> call) {
        return write(service, call, DEFAULT_TIMEOUT);
    }

    public <T> Mono<T> write(String service, Mono<T> call, Duration timeout) {
        return call.timeout(timeout)
                .transformDeferred(CircuitBreakerOperator.of(breaker(service)))
                .onErrorMap(error -> translate(service, error));
    }

    private CircuitBreaker breaker(String service) {
        return registry.circuitBreaker(service);
    }

    static Throwable translate(String service, Throwable error) {
        return switch (error) {
            case ShopException shop -> shop;
            case TimeoutException timeout -> new DownstreamTimeoutException(service, timeout);
            case CallNotPermittedException open -> new DownstreamUnavailableException(service, open);
            case WebClientResponseException response when response.getStatusCode().is5xxServerError() ->
                    new DownstreamUnavailableException(service, response);
            default -> RetryPolicy.isTransient(error) ? new DownstreamUnavailableException(service, error) : error;
        };
    }
}
