package com.shopmcp.order.scheduler;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.repository.ReturnRepository;
import com.shopmcp.order.service.ReturnService;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class ReturnRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(ReturnRecoveryJob.class);

    private final ReturnRepository returnRepository;
    private final ReturnService returnService;
    private final OrderProperties.Returns properties;
    private final Clock clock;

    public ReturnRecoveryJob(ReturnRepository returnRepository, ReturnService returnService,
                             OrderProperties orderProperties, Clock clock) {
        this.returnRepository = returnRepository;
        this.returnService = returnService;
        this.properties = orderProperties.returns();
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${shopmcp.order.returns.retry-delay}",
            initialDelayString = "${shopmcp.order.returns.retry-delay}")
    public Mono<Long> run() {
        return returnRepository.findUnfinished(clock.instant().minus(properties.retryAfter()),
                        properties.retryBatchSize())
                .concatMap(request -> returnService.finish(request)
                        .onErrorResume(error -> {
                            log.atError().setMessage("Could not finish an accepted return")
                                    .addKeyValue("returnId", request.id())
                                    .setCause(error)
                                    .log();
                            return Mono.empty();
                        }))
                .count()
                .onErrorResume(error -> {
                    log.atError().setMessage("Return recovery run failed").setCause(error).log();
                    return Mono.just(0L);
                });
    }
}
