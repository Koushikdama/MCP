package com.shopmcp.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.client.push.PushMessage;
import com.shopmcp.notification.client.push.PushSendResult;
import com.shopmcp.notification.client.push.PushSender;
import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.repository.PushDeviceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PushDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:16:03Z");
    private static final String USER_A = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String USER_B = "9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f";

    private PushDeviceRepository repository;
    private PushSender sender;
    private SimpleMeterRegistry meterRegistry;
    private PushDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        repository = mock(PushDeviceRepository.class);
        sender = mock(PushSender.class);
        meterRegistry = new SimpleMeterRegistry();
        when(repository.deleteByIds(anyList()))
                .thenAnswer(invocation -> Mono.just(invocation.<List<?>>getArgument(0).size()));
        dispatcher = new PushDispatcher(repository, sender, new PushProperties("mock", 10, 60, 4), meterRegistry);
    }

    @Test
    void userWithoutDevicesGetsNoPush() {
        when(repository.findByUserId(USER_A)).thenReturn(Flux.empty());

        StepVerifier.create(dispatcher.push(List.of(notification(USER_A, null))))
                .expectNext(PushOutcome.none())
                .verifyComplete();

        verify(sender, never()).send(any(PushMessage.class));
    }

    @Test
    void invalidTokensAreRemovedAndCountsAreSummed() {
        when(repository.findByUserId(USER_A)).thenReturn(Flux.just(device(USER_A, "a-1"), device(USER_A, "a-2")));
        when(repository.findByUserId(USER_B)).thenReturn(Flux.just(device(USER_B, "b-1")));
        when(sender.send(any(PushMessage.class))).thenAnswer(invocation -> {
            PushMessage message = invocation.getArgument(0);
            return Mono.just(message.tokens().contains("a-1")
                    ? new PushSendResult(1, 1, List.of("a-2"))
                    : PushSendResult.allSent(1));
        });

        StepVerifier.create(dispatcher.push(List.of(notification(USER_A, "ORDER"), notification(USER_B, "ORDER"))))
                .expectNext(new PushOutcome(2, 1))
                .verifyComplete();

        verify(repository).deleteByIds(List.of(PushDevice.idFor("a-2")));
        assertThat(meterRegistry.counter("notifications.push", "status", "sent").count()).isEqualTo(2.0);
        assertThat(meterRegistry.counter("notifications.push", "status", "failed").count()).isEqualTo(1.0);
        assertThat(meterRegistry.counter("notifications.push.devices.removed").count()).isEqualTo(1.0);
    }

    @Test
    void deviceLookupFailureIsSwallowed() {
        when(repository.findByUserId(USER_A)).thenReturn(Flux.error(new IllegalStateException("firestore down")));

        StepVerifier.create(dispatcher.push(List.of(notification(USER_A, null))))
                .expectNext(PushOutcome.none())
                .verifyComplete();

        assertThat(meterRegistry.counter("notifications.push", "status", "error").count()).isEqualTo(1.0);
    }

    @Test
    void dataLeavesOutMissingReferences() {
        Notification notification = notification(USER_A, null);

        assertThat(PushDispatcher.data(notification))
                .containsOnlyKeys("notificationId", "type")
                .containsEntry("notificationId", notification.id())
                .containsEntry("type", "LOW_STOCK");
    }

    private static Notification notification(String userId, String referenceType) {
        return Notification.create(userId, NotificationType.LOW_STOCK, "Low stock", "Only 2 left.", referenceType,
                referenceType == null ? null : "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a", NOW);
    }

    private static PushDevice device(String userId, String token) {
        return PushDevice.create(userId, token, PushPlatform.ANDROID, NOW);
    }
}
