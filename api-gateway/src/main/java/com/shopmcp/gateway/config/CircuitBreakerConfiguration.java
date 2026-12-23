package com.shopmcp.gateway.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import java.time.Duration;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class CircuitBreakerConfiguration {

    private static final float FAILURE_RATE_THRESHOLD = 50f;
    private static final int SLIDING_WINDOW_SIZE = 20;
    private static final Duration OPEN_STATE_DURATION = Duration.ofSeconds(30);
    private static final Duration TIME_LIMIT = Duration.ofSeconds(35);

    @Bean
    Customizer<ReactiveResilience4JCircuitBreakerFactory> defaultCircuitBreaker() {
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                .circuitBreakerConfig(CircuitBreakerConfig.custom()
                        .failureRateThreshold(FAILURE_RATE_THRESHOLD)
                        .slidingWindowSize(SLIDING_WINDOW_SIZE)
                        .minimumNumberOfCalls(SLIDING_WINDOW_SIZE)
                        .waitDurationInOpenState(OPEN_STATE_DURATION)
                        .build())
                .timeLimiterConfig(TimeLimiterConfig.custom().timeoutDuration(TIME_LIMIT).build())
                .build());
    }
}
