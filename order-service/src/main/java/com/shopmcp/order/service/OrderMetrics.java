package com.shopmcp.order.service;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class OrderMetrics {

    private static final String COMPENSATION_FAILURES = "order.compensation.failures";
    private static final String EXPIRY_PROCESSED = "order.expiry.job.processed";
    private static final String IDEMPOTENCY_REPLAYS = "idempotency.replays";
    private static final String STEP = "step";
    private static final String OUTCOME = "outcome";
    private static final String SCOPE = "scope";

    private final MeterRegistry registry;

    public OrderMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void compensationFailed(String step) {
        registry.counter(COMPENSATION_FAILURES, STEP, step).increment();
    }

    public void expiryProcessed(ExpiryOutcome outcome) {
        registry.counter(EXPIRY_PROCESSED, OUTCOME, outcome.tag()).increment();
    }

    public void idempotencyReplayed(String scope) {
        registry.counter(IDEMPOTENCY_REPLAYS, SCOPE, scope).increment();
    }
}
