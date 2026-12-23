package com.shopmcp.notification.scheduler;

import com.shopmcp.notification.config.NotificationProperties;
import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.repository.EmailLogRepository;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.repository.PushDeviceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class NotificationRetentionJob {

    static final String METRIC_PURGED = "notifications.purged";
    static final String METRIC_PURGE_FAILED = "notifications.purge.failed";
    static final String TAG_TABLE = "table";
    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionJob.class);

    private final NotificationRepository notificationRepository;
    private final EmailLogRepository emailLogRepository;
    private final PushDeviceRepository pushDeviceRepository;
    private final NotificationProperties.Retention retention;
    private final PushProperties pushProperties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public NotificationRetentionJob(NotificationRepository notificationRepository,
                                    EmailLogRepository emailLogRepository,
                                    PushDeviceRepository pushDeviceRepository, NotificationProperties properties,
                                    PushProperties pushProperties, MeterRegistry meterRegistry, Clock clock) {
        this.notificationRepository = notificationRepository;
        this.emailLogRepository = emailLogRepository;
        this.pushDeviceRepository = pushDeviceRepository;
        this.retention = properties.retention();
        this.pushProperties = pushProperties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    @Scheduled(cron = "${shopmcp.notification.retention.cron}", zone = "${shopmcp.notification.retention.zone}")
    public Mono<Void> purge() {
        return Mono.defer(() -> {
            Instant now = clock.instant();
            Instant readCutoff = now.minus(Duration.ofDays(retention.readNotificationDays()));
            Instant emailCutoff = now.minus(Duration.ofDays(retention.emailLogDays()));
            Instant deviceCutoff = now.minus(Duration.ofDays(pushProperties.staleDeviceDays()));
            return purgeReadNotifications(readCutoff)
                    .flatMap(notifications -> purgeEmailLogs(emailCutoff)
                            .flatMap(emailLogs -> purgeStaleDevices(deviceCutoff)
                                    .doOnNext(devices -> log.atInfo().setMessage("Retention purge")
                                            .addKeyValue("notifications", notifications)
                                            .addKeyValue("emailLogs", emailLogs)
                                            .addKeyValue("pushDevices", devices)
                                            .log())));
        }).onErrorResume(error -> {
            meterRegistry.counter(METRIC_PURGE_FAILED).increment();
            log.atError().setMessage("Retention purge failed").setCause(error).log();
            return Mono.empty();
        }).then();
    }

    private Mono<Long> purgeReadNotifications(Instant cutoff) {
        return deleteInBatches(() -> notificationRepository.deleteReadCreatedBefore(cutoff,
                        retention.deleteBatchSize()))
                .doOnNext(deleted -> recordPurged(NotificationRepository.COLLECTION, deleted));
    }

    private Mono<Long> purgeEmailLogs(Instant cutoff) {
        return deleteInBatches(() -> emailLogRepository.deleteCreatedBefore(cutoff, retention.deleteBatchSize()))
                .doOnNext(deleted -> recordPurged(EmailLogRepository.COLLECTION, deleted));
    }

    private Mono<Long> purgeStaleDevices(Instant cutoff) {
        return deleteInBatches(() -> pushDeviceRepository.deleteSeenBefore(cutoff, retention.deleteBatchSize()))
                .doOnNext(deleted -> recordPurged(PushDeviceRepository.COLLECTION, deleted));
    }

    private void recordPurged(String table, long deleted) {
        meterRegistry.counter(METRIC_PURGED, TAG_TABLE, table).increment(deleted);
    }

    private Mono<Long> deleteInBatches(Supplier<Mono<Integer>> deleteBatch) {
        return Mono.defer(deleteBatch)
                .repeat()
                .takeUntil(deleted -> deleted < retention.deleteBatchSize())
                .reduce(0L, (total, deleted) -> total + deleted);
    }
}
