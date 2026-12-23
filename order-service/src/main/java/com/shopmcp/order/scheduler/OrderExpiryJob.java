package com.shopmcp.order.scheduler;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.service.ExpiryOutcome;
import com.shopmcp.order.service.OrderCancellationService;
import com.shopmcp.order.service.OrderMetrics;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class OrderExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(OrderExpiryJob.class);

    private final OrderRepository orderRepository;
    private final OrderCancellationService cancellationService;
    private final OrderMetrics metrics;
    private final OrderProperties.ExpiryJob properties;
    private final Clock clock;

    public OrderExpiryJob(OrderRepository orderRepository, OrderCancellationService cancellationService,
                          OrderMetrics metrics, OrderProperties orderProperties, Clock clock) {
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.metrics = metrics;
        this.properties = orderProperties.expiryJob();
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${shopmcp.order.expiry-job.fixed-delay}",
            initialDelayString = "${shopmcp.order.expiry-job.initial-delay}")
    public Mono<Long> run() {
        return processBatch(clock.instant())
                .onErrorResume(error -> {
                    log.atError().setMessage("Order expiry run failed").setCause(error).log();
                    return Mono.just(0L);
                });
    }

    public Mono<Long> processBatch(Instant now) {
        return orderRepository.findExpired(now, properties.batchSize())
                .filter(order -> !order.isPaymentLocked(now))
                .flatMap(order -> cancellationService.expire(order)
                        .onErrorResume(error -> {
                            log.atError().setMessage("Could not expire order")
                                    .addKeyValue("orderId", order.getId())
                                    .setCause(error)
                                    .log();
                            return Mono.just(ExpiryOutcome.FAILED);
                        }), properties.concurrency())
                .doOnNext(metrics::expiryProcessed)
                .count();
    }
}
