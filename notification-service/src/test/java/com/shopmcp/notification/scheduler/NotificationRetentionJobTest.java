package com.shopmcp.notification.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.config.NotificationProperties;
import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.repository.EmailLogRepository;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.repository.PushDeviceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class NotificationRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-10-14T21:30:00Z");
    private static final int BATCH = 1000;

    private NotificationRepository notificationRepository;
    private EmailLogRepository emailLogRepository;
    private PushDeviceRepository pushDeviceRepository;
    private SimpleMeterRegistry meterRegistry;
    private NotificationRetentionJob job;

    @BeforeEach
    void setUp() {
        notificationRepository = mock(NotificationRepository.class);
        emailLogRepository = mock(EmailLogRepository.class);
        pushDeviceRepository = mock(PushDeviceRepository.class);
        when(pushDeviceRepository.deleteSeenBefore(any(), anyInt())).thenReturn(Mono.just(0));
        meterRegistry = new SimpleMeterRegistry();
        NotificationProperties properties = new NotificationProperties(Duration.ofSeconds(30), 4,
                new NotificationProperties.Retention("0 0 3 * * *", "Asia/Kolkata", 90, 30, BATCH));
        job = new NotificationRetentionJob(notificationRepository, emailLogRepository, pushDeviceRepository,
                properties, new PushProperties("mock", 10, 60, 4), meterRegistry, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void deletesInBatchesUntilABatchIsNotFull() {
        Instant readCutoff = NOW.minus(Duration.ofDays(90));
        Instant emailCutoff = NOW.minus(Duration.ofDays(30));
        when(notificationRepository.deleteReadCreatedBefore(readCutoff, BATCH))
                .thenReturn(Mono.just(BATCH), Mono.just(BATCH), Mono.just(3));
        when(emailLogRepository.deleteCreatedBefore(emailCutoff, BATCH)).thenReturn(Mono.just(0));
        Instant deviceCutoff = NOW.minus(Duration.ofDays(60));
        when(pushDeviceRepository.deleteSeenBefore(deviceCutoff, BATCH)).thenReturn(Mono.just(BATCH), Mono.just(7));

        StepVerifier.create(job.purge()).verifyComplete();

        verify(pushDeviceRepository, times(2)).deleteSeenBefore(deviceCutoff, BATCH);
        assertThat(meterRegistry.counter("notifications.purged", "table", "push_devices").count())
                .isEqualTo(1007.0);

        verify(notificationRepository, times(3)).deleteReadCreatedBefore(readCutoff, BATCH);
        verify(emailLogRepository, times(1)).deleteCreatedBefore(emailCutoff, BATCH);
        assertThat(meterRegistry.counter("notifications.purged", "table", "notifications").count())
                .isEqualTo(2003.0);
        assertThat(meterRegistry.counter("notifications.purged", "table", "email_logs").count()).isZero();
    }

    @Test
    void failureIsLoggedAndCountedWithoutFailingTheScheduler() {
        when(notificationRepository.deleteReadCreatedBefore(any(), anyInt()))
                .thenReturn(Mono.error(new IllegalStateException("firestore down")));

        StepVerifier.create(job.purge()).verifyComplete();

        verify(emailLogRepository, never()).deleteCreatedBefore(any(), eq(BATCH));
        assertThat(meterRegistry.counter("notifications.purge.failed").count()).isEqualTo(1.0);
    }
}
