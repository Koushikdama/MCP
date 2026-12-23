package com.shopmcp.order.config;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.order")
public record OrderProperties(Duration paymentWindow, Duration paymentLockLease, int reservationTtlMinutes,
                              Shipping shipping, ExpiryJob expiryJob, Idempotency idempotency) {

    public record Shipping(BigDecimal freeThreshold, BigDecimal fee) {
    }

    public record ExpiryJob(Duration fixedDelay, Duration initialDelay, int batchSize, int concurrency) {
    }

    public record Idempotency(Duration ttl, Duration staleClaimAfter, String cleanupCron, int cleanupBatchSize) {
    }
}
