package com.shopmcp.payment.service;

import com.shopmcp.payment.entity.PaymentFailureCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class PaymentMetrics {

    static final String SUCCEEDED = "payments.succeeded";
    static final String FAILED = "payments.failed";
    static final String REFUNDS = "refunds";
    static final String FAILURE_CODE_TAG = "failureCode";

    private final MeterRegistry registry;
    private final Counter succeeded;
    private final Counter refunds;

    public PaymentMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.succeeded = Counter.builder(SUCCEEDED).register(registry);
        this.refunds = Counter.builder(REFUNDS).register(registry);
    }

    public void paymentSucceeded() {
        succeeded.increment();
    }

    public void paymentFailed(PaymentFailureCode failureCode) {
        Counter.builder(FAILED).tag(FAILURE_CODE_TAG, failureCode.name()).register(registry).increment();
    }

    public void refundCompleted() {
        refunds.increment();
    }
}
