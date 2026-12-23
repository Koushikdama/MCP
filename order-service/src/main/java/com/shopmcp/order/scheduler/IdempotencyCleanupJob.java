package com.shopmcp.order.scheduler;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.service.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class IdempotencyCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupJob.class);

    private final IdempotencyService idempotencyService;
    private final int batchSize;

    public IdempotencyCleanupJob(IdempotencyService idempotencyService, OrderProperties properties) {
        this.idempotencyService = idempotencyService;
        this.batchSize = properties.idempotency().cleanupBatchSize();
    }

    @Scheduled(cron = "${shopmcp.order.idempotency.cleanup-cron}")
    public Mono<Long> run() {
        return deleteAllExpired()
                .onErrorResume(error -> {
                    log.atError().setMessage("Idempotency cleanup failed").setCause(error).log();
                    return Mono.just(0L);
                });
    }

    public Mono<Long> deleteAllExpired() {
        return idempotencyService.deleteExpired(batchSize)
                .expand(deleted -> deleted >= batchSize ? idempotencyService.deleteExpired(batchSize) : Mono.empty())
                .reduce(0L, (total, deleted) -> total + deleted);
    }
}
