package com.shopmcp.inventory.scheduler;

import com.shopmcp.inventory.config.InventoryProperties;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.service.ReservationService;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);

    private final ReservationService reservationService;
    private final InventoryProperties properties;
    private final Clock clock;

    public ReservationExpiryJob(ReservationService reservationService, InventoryProperties properties, Clock clock) {
        this.reservationService = reservationService;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${shopmcp.inventory.expiry.fixed-delay}",
            initialDelayString = "${shopmcp.inventory.expiry.initial-delay}")
    public Mono<Void> releaseExpired() {
        return Mono.defer(() -> {
            Instant cutoff = clock.instant().minus(properties.expiry().gracePeriod());
            return reservationService.findExpirable(cutoff, properties.expiry().batchSize())
                    .concatMap(this::expireSafely)
                    .filter(Boolean::booleanValue)
                    .count()
                    .doOnNext(this::logRun);
        }).onErrorResume(error -> {
            log.atError().setMessage("Reservation expiry run failed").setCause(error).log();
            return Mono.empty();
        }).then();
    }

    private Mono<Boolean> expireSafely(StockReservation reservation) {
        return reservationService.expire(reservation)
                .onErrorResume(error -> {
                    log.atError().setMessage("Reservation expiry failed")
                            .addKeyValue("reservationId", reservation.reservationId())
                            .addKeyValue("orderId", reservation.orderId())
                            .setCause(error)
                            .log();
                    return Mono.just(false);
                });
    }

    private void logRun(long expiredCount) {
        if (expiredCount > 0) {
            log.atWarn().setMessage("Expired reservations that order-service never released")
                    .addKeyValue("expiredCount", expiredCount)
                    .log();
        } else {
            log.atInfo().setMessage("Reservation expiry run finished").addKeyValue("expiredCount", expiredCount).log();
        }
    }
}
